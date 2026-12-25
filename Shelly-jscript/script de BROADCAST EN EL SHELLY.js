// ============================================================================
// BLE CONNECTOR - SHELLY PLUG M GEN3
// PROTOCOLO PUSH V2
// ============================================================================
//
// Funcionalidad:
//   - Clasificación de cargas Xiaomi y dispositivos de pulsos.
//   - Programación de corte y reconexión.
//   - Publicación BLE de eventos, muestras y heartbeats.
//   - Identificación de sesión y secuencia.
//   - Timestamp de origen.
//   - Sincronización horaria desde Android.
//
// FORMATO PUSH V2 (Manufacturer Data Shelly 0x0BA9)
//
//   Byte  0-1  Firma                 "XP"
//   Byte  2    Versión               2
//   Byte  3    Tipo de mensaje
//   Byte  4-5  Sesión                uint16
//   Byte  6-7  Secuencia             uint16
//   Byte  8-11 Timestamp Unix        uint32 segundos
//   Byte 12    Estado                 uint8
//   Byte 13    Estado del relé        uint8
//   Byte 14    Flags                  uint8
//   Byte 15-16 Potencia               uint16, 0.1 W
//   Byte 17-18 Tensión                uint16, 0.1 V
//   Byte 19-20 Corriente              uint16, 0.001 A
//
// TIPOS DE MENSAJE
//   0 = STARTUP
//   1 = EVENT
//   2 = SAMPLE
//   3 = HEARTBEAT
//
// ESTADOS
//   0 = INACTIVO
//   1 = CARGANDO_XIAOMI
//   2 = ESPERA_CORTE
//   3 = CORTE_ACTIVO
//   4 = DISPOSITIVO_PULSOS
//   5 = ENCHUFE_APAGADO
//
// FLAGS
//   Bit 0 = Potencia válida
//   Bit 1 = Tensión válida
//   Bit 2 = Corriente válida
//   Bit 3 = Timestamp válido
//
// ============================================================================


// ============================================================================
// AJUSTES DE HORARIO Y ZONA
// ============================================================================

let HORA_FIN = 7;              // Hora objetivo de la mañana (07:15)
let MIN_FIN = 15;
let OFFSET_ESPANA = 1;         // +1 invierno (CET), +2 verano (CEST)


// ============================================================================
// PERFILES DE CONSUMO (WATIOS)
// ============================================================================

let XIAOMI_MIN_W = 3.0;        // Por debajo de 3.0W = dejó de cargar
let XIAOMI_MAX_W = 18.0;       // Margen superior seguro para cargador Xiaomi
let PULSOS_UMBRAL_W = 25.0;    // Pico que identifica manta/aparato de pulsos

// Ventana de memoria: 30 muestras cada 10s = 5 minutos.
let INTERVALO_MS = 10000;
let VENTANA_MUESTRAS = 30;

// Umbral a partir del cual consideramos que existe consumo activo.
// Se utiliza para decidir si publicamos telemetría periódica.
let UMBRAL_CARGA_ACTIVA_W = 1.0;

// Heartbeat cuando no hay telemetría activa.
let HEARTBEAT_MS = 120000;

// Una emisión advertiseOnce dura 3 segundos.
// Esperamos algo más antes de repetir el mismo mensaje.
let REPETICION_ADV_MS = 3500;


// ============================================================================
// COMPONENTES VIRTUALES Y ESTADO
// ============================================================================

let vcEvento = Virtual.getHandle("text:200");
let vcEstado = Virtual.getHandle("text:201");

let pulsoTimer = null;
let advTimer = null;
let colaBLE = [];
let desfaseRelojManual = 0;

// Modos:
// "LIBRE", "XIAOMI", "PULSOS", "ESPERA_CORTE",
// "CORTE_ACTIVO", "APAGADO"

let historialW = [];
let modoActual = "LIBRE";

let corteAutomaticoActivo = false;

// Estado de la comunicación Push.
let sesionPush = Math.floor(Math.random() * 65536);
let secuenciaPush = 0;

let ultimoPushMs = 0;


// ============================================================================
// CONSTANTES DEL PROTOCOLO PUSH V2
// ============================================================================

let PUSH_VERSION = 2;

let PUSH_STARTUP = 0;
let PUSH_EVENT = 1;
let PUSH_SAMPLE = 2;
let PUSH_HEARTBEAT = 3;

let PUSH_FLAG_POWER = 1;
let PUSH_FLAG_VOLTAGE = 2;
let PUSH_FLAG_CURRENT = 4;
let PUSH_FLAG_TIMESTAMP = 8;


// ============================================================================
// UTILIDADES TEMPORALES
// ============================================================================

// Devuelve el uptime del Shelly en milisegundos.
// Se utiliza como reloj monotónico para medir intervalos.

function obtenerTiempoMonotonicoMs() {
	let sys = Shelly.getComponentStatus("sys") || {};
	return (sys.uptime || 0) * 1000;
}


// Devuelve el timestamp Unix en segundos.
//
// Prioridad:
//   1. Reloj del sistema.
//   2. Reloj sincronizado manualmente desde Android.
//   3. Cero si no existe una hora fiable.

function obtenerUnixTimestamp() {
	let ahora = Date.now();
	
	if (ahora > 1700000000000) {
		return Math.floor(ahora / 1000);
	}
	
	let sys = Shelly.getComponentStatus("sys") || {};
	
	if (desfaseRelojManual > 0) {
		return Math.floor(desfaseRelojManual + (sys.uptime || 0));
	}
	
	return 0;
}


function obtenerHoraActual() {
	let sys = Shelly.getComponentStatus("sys") || {};
	
	if (sys.time && sys.time.indexOf(":") !== -1) {
		let p = sys.time.split(":");
		
		return {
			h: parseInt(p[0], 10),
			m: parseInt(p[1], 10),
			texto: sys.time
		};
	}
	
	if (desfaseRelojManual > 0) {
		let unixEstimado = desfaseRelojManual + (sys.uptime || 0);
		let segDia = (unixEstimado + (OFFSET_ESPANA * 3600)) % 86400;
		
		let h = Math.floor(segDia / 3600);
		let m = Math.floor((segDia % 3600) / 60);
		
		let txt =
		(h < 10 ? "0" : "") + h + ":" +
		(m < 10 ? "0" : "") + m;
		
		return { h: h, m: m, texto: txt };
	}
	
	return null;
}


function formatearHora(totalMinutos) {
	let m = ((totalMinutos % 1440) + 1440) % 1440;
	
	let hh = Math.floor(m / 60);
	let mm = m % 60;
	
	return (hh < 10 ? "0" : "") + hh + ":" +
	(mm < 10 ? "0" : "") + mm;
}


// ============================================================================
// CODIFICACIÓN BINARIA
// ============================================================================

// Añade un entero de 16 bits en orden Big Endian.

function agregarUint16(datos, valor) {
	datos.push((valor >> 8) & 0xFF);
	datos.push(valor & 0xFF);
}


// Añade un entero de 32 bits en orden Big Endian.

function agregarUint32(datos, valor) {
	datos.push((valor >>> 24) & 0xFF);
	datos.push((valor >>> 16) & 0xFF);
	datos.push((valor >>> 8) & 0xFF);
	datos.push(valor & 0xFF);
}


// Convierte una medida a uint16 con factor de escala.
//
// 0xFFFF representa una medida no disponible.
// El máximo valor válido es 0xFFFE.

function codificarMedida(valor, factor) {
	if (typeof valor !== "number" || !isFinite(valor) || valor < 0) {
		return 65535;
	}
	
	let resultado = Math.round(valor * factor);
	
	if (resultado > 65534) resultado = 65534;
	
	return resultado;
}


// Convierte un array de bytes en una cadena binaria.

function bytesACadena(datos) {
	let resultado = "";
	
	for (let i = 0; i < datos.length; i++) {
		resultado += String.fromCharCode(datos[i]);
	}
	
	return resultado;
}


// ============================================================================
// ESTADO DEL DISPOSITIVO
// ============================================================================

function codigoDesdeModo() {
	if (modoActual === "XIAOMI") return 1;
	if (modoActual === "ESPERA_CORTE") return 2;
	if (modoActual === "CORTE_ACTIVO") return 3;
	if (modoActual === "PULSOS") return 4;
	if (modoActual === "APAGADO") return 5;
	
	return 0;
}


function nombreDesdeCodigo(codigo) {
	let nombresEstado = [
    "INACTIVO",
    "CARGANDO",
    "ESPERA_CORTE",
    "CORTE_ACTIVO",
    "MANTA_PULSOS",
    "APAGADO"
	];
	
	return nombresEstado[codigo] || "INFO";
}


// ============================================================================
// CONSTRUCCIÓN DEL MENSAJE PUSH V2
// ============================================================================

// Construye el payload normalizado del dispositivo.
//
// El número de secuencia se incrementa al construir el mensaje.
// Si se repite una emisión, se reutiliza exactamente el mismo payload.

function construirMensajePush(tipoMensaje, sw) {
	let datos = [];
	
	let unix = obtenerUnixTimestamp();
	
	let estado = codigoDesdeModo();
	
	let releActivo = sw && sw.output === true ? 1 : 0;
	
	let potencia = codificarMedida(
    sw ? sw.apower : null,
    10
	);
	
	let tension = codificarMedida(
    sw ? sw.voltage : null,
    10
	);
	
	let corriente = codificarMedida(
    sw ? sw.current : null,
    1000
	);
	
	let flags = 0;
	
	if (potencia !== 65535) flags |= PUSH_FLAG_POWER;
	if (tension !== 65535) flags |= PUSH_FLAG_VOLTAGE;
	if (corriente !== 65535) flags |= PUSH_FLAG_CURRENT;
	if (unix > 0) flags |= PUSH_FLAG_TIMESTAMP;
	
	secuenciaPush++;
	
	if (secuenciaPush > 65535) {
		secuenciaPush = 0;
	}
	
	// Firma "XP".
	datos.push(0x58);
	datos.push(0x50);
	
	// Versión y tipo.
	datos.push(PUSH_VERSION);
	datos.push(tipoMensaje);
	
	// Sesión y secuencia.
	agregarUint16(datos, sesionPush);
	agregarUint16(datos, secuenciaPush);
	
	// Timestamp Unix.
	agregarUint32(datos, unix);
	
	// Estado, relé y flags.
	datos.push(estado);
	datos.push(releActivo);
	datos.push(flags);
	
	// Magnitudes.
	agregarUint16(datos, potencia);
	agregarUint16(datos, tension);
	agregarUint16(datos, corriente);
	
	print("[PUSH] Construido: tipo=" + tipoMensaje +
	", sesion=" + sesionPush +
	", secuencia=" + secuenciaPush +
	", estado=" + modoActual);
	
	return bytesACadena(datos);
}


// ============================================================================
// EMISIÓN BLE
// ============================================================================

// Emite un payload durante los 3 segundos definidos por Shelly.
//
// No se lanzan llamadas sucesivas cada 1.2 segundos.
// Los mensajes de evento pueden repetirse una vez, esperando a que
// termine la emisión anterior.
//
// La repetición reutiliza el mismo payload y, por tanto, la misma secuencia.

// Procesa secuencialmente los mensajes pendientes de emisión BLE.
//
// Cada mensaje se emite durante su turno completo.
// Si requiere repetición, se vuelve a emitir antes de pasar al siguiente.
// La propiedad fase identifica si se trata de la primera emisión o repetición.

function procesarColaBLE() {
	
	if (advTimer !== null) return;
	if (colaBLE.length === 0) return;
	
	let mensaje = colaBLE[0];
	let esRepeticion = mensaje.fase === 1;
	
	if (typeof BLE === "undefined" ||
	typeof BLE.AdvBuilder === "undefined") {
		
		print("ERROR: API BLE no disponible.");
		return;
	}
	
	BLE.AdvBuilder.reset();
	
	if (!BLE.AdvBuilder.addShellyManufacturerData(mensaje.payload)) {
		
		print("ERROR: No se pudo construir Manufacturer Data.");
		
		// Retirar el mensaje que no se ha podido construir.
		colaBLE.splice(0, 1);
		
		// Continuar con el siguiente mensaje pendiente.
		advTimer = Timer.set(1000, false, function() {
			advTimer = null;
			procesarColaBLE();
		});
		
		return;
	}
	
	let advData = BLE.AdvBuilder.build();
	
	let secuenciaMensaje =
    (mensaje.payload.charCodeAt(6) << 8) |
	mensaje.payload.charCodeAt(7);
	
	if (esRepeticion) {
		print("[BLE] Repitiendo mensaje. Secuencia=" +
	secuenciaMensaje);
	} else {
		print("[BLE] Emitiendo: secuencia=" +
		secuenciaMensaje);
	}
	
	let aceptado = BLE.advertiseOnce(advData);
	
	if (!aceptado) {
		
		print("ERROR: Shelly ha rechazado el anuncio BLE.");
		
		// Mantener el mensaje pendiente y volver a intentarlo.
		advTimer = Timer.set(1000, false, function() {
			advTimer = null;
			procesarColaBLE();
		});
		
		return;
	}
	
	print("[BLE] Resultado emision: ACEPTADO");
	
	ultimoPushMs = obtenerTiempoMonotonicoMs();
	
	// Primera emisión de un mensaje que requiere repetición.
	if (!esRepeticion && mensaje.repetir) {
		
		mensaje.fase = 1;
	
	} else {
		
		// El mensaje ya se ha emitido todas las veces necesarias.
		colaBLE.splice(0, 1);
	}
	
	// Esperar a que termine el anuncio antes de procesar el siguiente.
	advTimer = Timer.set(REPETICION_ADV_MS, false, function() {
		advTimer = null;
		procesarColaBLE();
	});
}


// Incorpora un mensaje a la cola de emisiones BLE.
//
// Si no hay ninguna emisión pendiente, comienza inmediatamente.
// Si existe una emisión en curso, espera su turno.

function emitirPayloadBLE(payload, repetir) {
	
	if (typeof BLE === "undefined" ||
	typeof BLE.AdvBuilder === "undefined") {
		
		print("ERROR: API BLE no disponible.");
		return;
	}
	
	colaBLE.push({
		payload: payload,
		repetir: repetir === true,
		fase: 0
	});
	
	procesarColaBLE();
}


// Construye y emite un mensaje Push.

function emitirMensajePush(tipoMensaje, sw, repetir) {
	let payload = construirMensajePush(tipoMensaje, sw);
	
	emitirPayloadBLE(payload, repetir === true);
}


// ============================================================================
// REGISTRO DE EVENTOS
// ============================================================================

// Registra un evento relevante.
//
// Los eventos se conservan en KVS.
// Las muestras periódicas no pasan por esta función, evitando escrituras
// persistentes cada 10 segundos.

function guardarLogKVS(linea) {
	Shelly.call("KVS.Get", { key: "log_xiaomi" }, function(res, err_code) {
		let actual =
		(err_code === 0 && res && res.value) ? res.value : "";
		
		let nuevo = actual ? (actual + "\n" + linea) : linea;
		
		while (nuevo.length > 240) {
			let salto = nuevo.indexOf("\n");
			
			nuevo = (salto !== -1)
			? nuevo.slice(salto + 1)
			: nuevo.slice(nuevo.length - 240);
		}
		
		Shelly.call("KVS.Set", {
			key: "log_xiaomi",
			value: nuevo
		});
	});
}


function registrar(texto, codigoEstado, tipoMensaje) {
	let reloj = obtenerHoraActual();
	
	let etiquetaHora = reloj ? reloj.texto : "SIN_RELOJ";
	
	let linea = "[" + etiquetaHora + "] " + texto;
	
	print(linea);
	
	if (vcEstado && codigoEstado !== undefined && codigoEstado !== null) {
		vcEstado.setValue(nombreDesdeCodigo(codigoEstado));
	}
	
	if (vcEvento) {
		vcEvento.setValue(linea.slice(0, 250));
	}
	
	let tipo = (tipoMensaje === undefined || tipoMensaje === null)
    ? PUSH_EVENT
    : tipoMensaje;
	
	let sw = Shelly.getComponentStatus("switch:0");
	
	emitirMensajePush(tipo, sw, true);
	
	guardarLogKVS(linea);
}


// ============================================================================
// DETECCIÓN DE CAMBIOS DEL RELÉ
// ============================================================================

function procesarEstadoRele(output) {
	if (typeof output !== "boolean") return;
	
	if (!output) {
		// Durante el corte automático no se debe confundir el apagado
		// temporal con un apagado manual del usuario.
		if (corteAutomaticoActivo) return;
		
		if (modoActual !== "APAGADO") {
			cancelarTemporizadorCorte(null);
			
			historialW = [];
			modoActual = "APAGADO";
			
			print("[RELE] Transicion detectada: ENCENDIDO -> APAGADO");
			
			registrar("Enchufe APAGADO.", 5);
		}
		
		return;
	}
	
	if (modoActual === "APAGADO") {
		modoActual = "LIBRE";
		historialW = [];
		
		print("[RELE] Transicion detectada: APAGADO -> ENCENDIDO");
		
		registrar("Enchufe ENCENDIDO.", 0);
	}
}


// ============================================================================
// SINCRONIZACIÓN HORARIA Y DETECCIÓN DE CAMBIOS
// ============================================================================

Shelly.addStatusHandler(function(event) {
	if (!event || !event.delta) return;
	
	// Sincronización horaria desde Android.
	if (event.component === "number:201" &&
	typeof event.delta.value === "number") {
		
		let unixApp = event.delta.value;
		
		if (unixApp > 1700000000) {
			let sys = Shelly.getComponentStatus("sys") || {};
			
			desfaseRelojManual = unixApp - (sys.uptime || 0);
			
			registrar("Reloj sincronizado por App Android.", codigoDesdeModo());
		}
	}
	
	// Detección inmediata de cambios del relé.
	if (event.component === "switch:0" &&
	typeof event.delta.output === "boolean") {
		
		procesarEstadoRele(event.delta.output);
	}
});


// ============================================================================
// CONTROL DEL TEMPORIZADOR DE CORTE
// ============================================================================

function cancelarTemporizadorCorte(motivo) {
	if (pulsoTimer !== null) {
		Timer.clear(pulsoTimer);
		pulsoTimer = null;
		
		if (motivo) {
			registrar(motivo, 0);
		}
	}
}


function programarPulsoReconexion(watiosActuales) {
	if (pulsoTimer !== null) return;
	
	let reloj = obtenerHoraActual();
	
	let esperaMin = 240;
	let infoHora = "sin reloj (respaldo 4h)";
	
	if (reloj) {
		let ahoraMin = reloj.h * 60 + reloj.m;
		let objetivoMin = HORA_FIN * 60 + MIN_FIN;
		
		let faltan = objetivoMin - ahoraMin;
		
		if (faltan <= 30) {
			faltan += 1440;
		}
		
		esperaMin = Math.min(
		570,
		Math.max(1, Math.floor(faltan * 0.75) - 15)
		);
		
		let horaReinicio = formatearHora(ahoraMin + esperaMin);
		
		infoHora = "corte a las " + horaReinicio +
		" (" + esperaMin + "m)";
	}
	
	modoActual = "ESPERA_CORTE";
	
	registrar(
    "FIN XIAOMI (" + watiosActuales + "W). " + infoHora,
    2
	);
	
	pulsoTimer = Timer.set(esperaMin * 60000, false, function() {
		pulsoTimer = null;
		
		corteAutomaticoActivo = true;
		modoActual = "CORTE_ACTIVO";
		historialW = [];
		
		registrar("CORTE 15s iniciando...", 3);
		print("[CORTE] Solicitando apagado del rele.");
		
		Shelly.call("Switch.Set", {
			id: 0,
			on: false
		});
		
		Timer.set(15000, false, function() {
			
			print("[CORTE] Solicitando reconexion del rele.");
			
			Shelly.call("Switch.Set", {
				id: 0,
				on: true
			});
			
			corteAutomaticoActivo = false;
			modoActual = "LIBRE";
			historialW = [];
			
			registrar("ENCHUFE REACTIVADO.", 0);
		});
	});
}

// ============================================================================
// CLASIFICACIÓN DE CARGAS
// ============================================================================

// Actualiza la ventana deslizante de potencia.

function actualizarHistorialPotencia(w) {
	historialW.push(w);
	
	if (historialW.length > VENTANA_MUESTRAS) {
		historialW.splice(0, 1);
	}
	
	let picoVentana = 0;
	
	for (let i = 0; i < historialW.length; i++) {
		if (historialW[i] > picoVentana) {
			picoVentana = historialW[i];
		}
	}
	
	return picoVentana;
}


// Comprueba si las tres últimas muestras están dentro del rango Xiaomi.

function detectarXiaomi() {
	if (historialW.length < 3) return false;
	
	let n = historialW.length;
	
	return (
    historialW[n - 1] >= XIAOMI_MIN_W &&
    historialW[n - 1] <= XIAOMI_MAX_W &&
	
    historialW[n - 2] >= XIAOMI_MIN_W &&
    historialW[n - 2] <= XIAOMI_MAX_W &&
	
    historialW[n - 3] >= XIAOMI_MIN_W &&
    historialW[n - 3] <= XIAOMI_MAX_W
	);
}


function actualizarClasificacion(w) {
	let picoVentana = actualizarHistorialPotencia(w);
	
	// PRIORIDAD 1: Dispositivo de pulsos.
	if (picoVentana >= PULSOS_UMBRAL_W) {
		cancelarTemporizadorCorte(null);
		
		if (modoActual !== "PULSOS") {
			modoActual = "PULSOS";
			
			registrar(
			"Manta/Dispositivo pulsos activo (pico " +
			picoVentana + "W).",
			4
			);
		}
		
		return;
	}
	
	// Fin de dispositivo de pulsos tras cinco minutos sin picos.
	if (modoActual === "PULSOS") {
		modoActual = "LIBRE";
		
		registrar(
		"Manta/Dispositivo pulsos apagado o desconectado.",
		0
		);
		
		return;
	}
	
	// PRIORIDAD 2: Detección de cargador Xiaomi.
	let ultimas3EnRango = detectarXiaomi();
	
	if (ultimas3EnRango) {
		if (modoActual === "ESPERA_CORTE") {
			cancelarTemporizadorCorte(
			"Carga manual (" + w + "W): corte cancelado."
			);
		}
		
		if (modoActual !== "XIAOMI") {
			modoActual = "XIAOMI";
			
			registrar(
			"CARGANDO XIAOMI (" + w + "W). Vigilando.",
			1
			);
		}
		
	} else if (modoActual === "XIAOMI" &&
	w < XIAOMI_MIN_W) {
		
		programarPulsoReconexion(w);
	}
}


// ============================================================================
// PUBLICACIÓN DE TELEMETRÍA
// ============================================================================

// Publica una muestra de potencia cuando existe consumo activo.
//
// La clasificación se procesa independientemente.
// Una carga todavía no identificada también genera telemetría.

function publicarMuestra(sw) {
	
	print("[MUESTRA] Potencia=" + sw.apower +
	" W, tension=" + sw.voltage +
	" V, corriente=" + sw.current +
	" A");
	
	emitirMensajePush(PUSH_SAMPLE, sw, false);
}


// Publica heartbeat cuando no hay telemetría activa.

function comprobarHeartbeat(sw) {
	let ahora = obtenerTiempoMonotonicoMs();
	
	if ((ahora - ultimoPushMs) >= HEARTBEAT_MS) {
		
		print("[HEARTBEAT] Sin telemetria reciente. " +
		"Publicando heartbeat.");
		
		emitirMensajePush(PUSH_HEARTBEAT, sw, false);
	}
}


// ============================================================================
// BUCLE PRINCIPAL DE ANÁLISIS Y TELEMETRÍA
// ============================================================================

Timer.set(INTERVALO_MS, true, function() {
	
	// Diagnóstico de la periodicidad real del temporizador.
	let ahoraBucleMs = obtenerTiempoMonotonicoMs();
	
	contadorBucle++;
	
	let intervaloBucleMs = (ultimaEjecucionBucleMs === null)
    ? 0
    : ahoraBucleMs - ultimaEjecucionBucleMs;
	
	ultimaEjecucionBucleMs = ahoraBucleMs;
	
	print("[TIMER] Iteracion=" + contadorBucle +
	", uptime=" + ahoraBucleMs +
	" ms, intervalo=" + intervaloBucleMs + " ms");
	
	let sw = Shelly.getComponentStatus("switch:0");
	
	if (!sw) return;
	
	// Comprobar el estado del relé.
	procesarEstadoRele(sw.output);
	
	// Si el relé está apagado, no hay muestras de consumo.
	if (!sw.output) {
		comprobarHeartbeat(sw);
		return;
	}
	
	let w = (typeof sw.apower === "number" && isFinite(sw.apower))
    ? sw.apower
    : 0;
	
	// Clasificación de la carga.
	actualizarClasificacion(w);
	
	// Publicación de telemetría independiente de la clasificación.
	if (w >= UMBRAL_CARGA_ACTIVA_W) {
	publicarMuestra(sw);
	} else {
		comprobarHeartbeat(sw);
	}
});


// ============================================================================
// INICIALIZACIÓN
// ============================================================================

// Obtiene el estado real del relé y publica el mensaje de arranque.
//
// No se presupone que el dispositivo arranque encendido o apagado.

Timer.set(1000, false, function() {
	let sw = Shelly.getComponentStatus("switch:0");
	
	if (!sw) {
		print("ERROR: No se ha podido obtener switch:0 al arrancar.");
		return;
	}
	
	historialW = [];
	
	corteAutomaticoActivo = false;
	
	modoActual = sw.output ? "LIBRE" : "APAGADO";
	
	print("[INIT] Script Push v2 iniciado");
	print("[INIT] Firma=XP, version=2");
	print("[INIT] Sesion=" + sesionPush);
	print("[INIT] Estado inicial: rele=" + (sw.output ? "ON" : "OFF") +
	", modo=" + modoActual);
	
	registrar(
    "Script Push v2 iniciado. Relé: " +
    (sw.output ? "ENCENDIDO" : "APAGADO") +
    ". Sesión: " + sesionPush,
    codigoDesdeModo(),
    PUSH_STARTUP
	);
});
