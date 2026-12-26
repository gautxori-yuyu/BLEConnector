// ============================================================================
// BLE CONNECTOR - SHELLY PLUG M GEN3
// ARQUITECTURA EVENT-DRIVEN + AUTO-APRENDIZAJE CLUSTERING 1D + PERSISTENCIA KVS
// ============================================================================
//
// FORMATO PUSH V2 (Manufacturer Data Shelly 0x0BA9 - 21 bytes)
//   Byte  0-1  Firma                 "XP"
//   Byte  2    Versión               2
//   Byte  3    Tipo de mensaje       0=STARTUP, 1=EVENT, 2=SAMPLE, 3=HEARTBEAT
//   Byte  4-5  Sesión                uint16
//   Byte  6-7  Secuencia             uint16
//   Byte  8-11 Timestamp Unix        uint32 segundos
//   Byte 12    Estado                uint8 (0..4=Shelly, 5+=Perfiles en KVS)
//   Byte 13    Estado del relé       uint8 (0=OFF, 1=ON)
//   Byte 14    Flags                 uint8 (Bit0=W, Bit1=V, Bit2=A, Bit3=Time)
//   Byte 15-16 Potencia              uint16, 0.1 W
//   Byte 17-18 Tensión               uint16, 0.1 V
//   Byte 19-20 Corriente             uint16, 0.001 A
//
// ============================================================================

// ============================================================================
// 1. CONFIGURACIÓN ÚNICA (PARÁMETROS AJUSTABLES POR EL USUARIO)
// ============================================================================

// --- Componentes Virtuales (intercambio en tiempo real con Android) ---
let VC_ESTADO_EVENTO = "text:200";   // Estado actual + último evento
let VC_SYNC_HORA     = "number:201"; // Escritura de Unix timestamp desde Android

// --- Claves KVS para persistencia discreta de dispositivos ---
let KVS_KEY_INDEX    = "dev_index";  // Array JSON con IDs de dispositivos registrados
let KVS_PREFIJO_DEV  = "dev_";       // Prefijo de cada perfil: dev_<ID>
let KVS_KEY_LOG      = "log_xiaomi"; // Histórico circular de eventos

// --- Horario para cargas con ciclo nocturno ---
let HORA_FIN      = 7;    // Hora objetivo de la mañana (07:15)
let MIN_FIN       = 15;
let OFFSET_ESPANA = 1;    // +1 invierno (CET), +2 verano (CEST)

// --- Tiempos base de análisis, detección y auto-aprendizaje ---
let UMBRAL_CARGA_ACTIVA_W          = 1.0;    // W mínimos para consumo activo
let VENTANA_BASE_MS                = 45000;  // Base temporal (45s) para escalar perfiles
let TIEMPO_DETECCION_DESCONOCIDO_MS = 60000; // 60s activo sin encajar -> Estado DESCONOCIDO
let TIEMPO_SALIDA_DESCONOCIDO_MS   = 10000;  // 10s en cero para consolidar aprendizaje
let MAX_MUESTRAS_APRENDIZAJE       = 16;     // Máximo de puntos de ciclo en RAM para clustering
let SALTO_MINIMO_CLUSTER_W         = 2.2;    // Salto mínimo en W para separar niveles (N1..Nn)

// --- Parámetros de cada arquetipo físico (multiplicadores sobre VENTANA_BASE_MS) ---
let ARQUETIPOS = {
	PULSANTE:  { prio: 20, multMin: 1.0,  multMax: 3.55, multSalida: 1.0,  ceros: true  }, // 45s..160s, salida 45s
	VARIABLE:  { prio: 15, multMin: 1.0,  multMax: 2.0,  multSalida: 0.45, ceros: true  }, // 45s..90s,  salida 20s
	CONTINUO:  { prio: 10, multMin: 0.67, multMax: 0.67, multSalida: 0.11, ceros: false }  // 30s..30s,  salida 5s
};

// --- Protocolo BLE Push V2 ---
let PUSH_VERSION              = 2;
let PUSH_STARTUP              = 0;
let PUSH_EVENT                = 1;
let PUSH_SAMPLE               = 2;
let PUSH_HEARTBEAT            = 3;

let PUSH_FLAG_POWER           = 1;
let PUSH_FLAG_VOLTAGE         = 2;
let PUSH_FLAG_CURRENT         = 4;
let PUSH_FLAG_TIMESTAMP       = 8;

let HEARTBEAT_MAX_SILENCIO_MS = 115000; // Plazo máximo de silencio BLE (< 120s)
let REPETICION_ADV_MS         = 3500;   // Espera entre emisiones BLE (anuncio dura 3s)

// --- Estados base del dispositivo Shelly (los perfiles empiezan en ESTADO_BASE_PERFILES) ---
let ESTADO_INACTIVO      = 0;
let ESTADO_APAGADO       = 1;
let ESTADO_ESPERA_CORTE  = 2;
let ESTADO_CORTE_ACTIVO  = 3;
let ESTADO_DESCONOCIDO   = 4;
let ESTADO_BASE_PERFILES = 5;

let NOMBRES_ESTADOS_BASE = [
"INACTIVO",
"APAGADO",
"ESPERA_CORTE",
"CORTE_ACTIVO",
"DESCONOCIDO"
];

// --- Perfiles semilla predefinidos (se migran automáticamente a KVS al arrancar) ---
// Campos:
//   id:                Identificador interno único
//   nombre:            Nombre legible
//   tipo:              "CONTINUO" | "PULSANTE" | "VARIABLE"
//   consumo:           { minW, maxW, picoMinW (opcional) }
//   cicloCargaNocturno: true si requiere corte/rearme programado antes de HORA_FIN
//   niveles:           Fronteras de potencia media [minN1, maxN1/minN2, ..., maxNn]
let PERFILES_SEMILLA = [
{
    id: "MANTA_PULSOS",
    nombre: "Manta/Pulsos",
    tipo: "PULSANTE",
    consumo: { minW: 3.0, maxW: 150.0, picoMinW: 25.0 },
    cicloCargaNocturno: false,
    niveles: [3.0, 14.5, 17.5, 22.5, 150.0]
},
{
    id: "XIAOMI",
    nombre: "Cargador Xiaomi",
    tipo: "CONTINUO",
    consumo: { minW: 3.0, maxW: 18.0 },
    cicloCargaNocturno: true,
    niveles: []
}
];

// ============================================================================
// 2. COMPILADOR DE PERFILES Y DIMENSIONAMIENTO DE VENTANA
// ============================================================================

function compilarPerfiles(listaCruda) {
	let compilados = [];
	
	for (let i = 0; i < listaCruda.length; i++) {
		let u = listaCruda[i];
		let minW = (u.consumo && typeof u.consumo.minW === "number") ? u.consumo.minW : 2.0;
		let maxW = (u.consumo && typeof u.consumo.maxW === "number") ? u.consumo.maxW : 3500.0;
		let arq = ARQUETIPOS[u.tipo] || ARQUETIPOS.CONTINUO;
		
		// 1. Deducción de comportamiento dinámico según arquetipo físico
		let p = {
			codigo: ESTADO_BASE_PERFILES + i,
			id: u.id,
			nombre: u.nombre || u.id,
			tipo: u.tipo || "CONTINUO",
			prioridad: arq.prio,
			ventanaMinMs: Math.round(VENTANA_BASE_MS * arq.multMin),
			ventanaMaxMs: Math.round(VENTANA_BASE_MS * arq.multMax),
			tiempoSalidaMs: Math.round(VENTANA_BASE_MS * arq.multSalida),
			permiteCeros: arq.ceros,
			mediaMinW: minW,
			mediaMaxW: maxW,
			picoMinW: (u.consumo && typeof u.consumo.picoMinW === "number")
			? u.consumo.picoMinW
			: (arq.ceros ? Math.max(20.0, minW * 2.5) : minW),
			cicloCargaNocturno: u.cicloCargaNocturno === true,
			subestados: [],
			histeresisSubestadoW: 0
		};
		
		// 2. Generación automática de subestados e histéresis proporcional al escalón más estrecho
		if (u.niveles && u.niveles.length >= 2) {
			let escalonMinimo = 9999;
			for (let k = 0; k < u.niveles.length - 1; k++) {
				let minN = u.niveles[k];
				let maxN = u.niveles[k + 1];
				let ancho = maxN - minN;
				if (ancho > 0 && ancho < escalonMinimo) escalonMinimo = ancho;
				
				p.subestados.push({
					nivel: k + 1,
					nombre: "N" + (k + 1),
					minMediaW: minN,
					maxMediaW: maxN
				});
			}
			p.histeresisSubestadoW = Math.min(2.0, Math.round(escalonMinimo * 0.15 * 10) / 10);
		}
		
		compilados.push(p);
	}
	
	// Ordenar por prioridad descendente para evaluación (mJS no soporta Array.sort)
	for (let i = 0; i < compilados.length - 1; i++) {
		for (let j = 0; j < compilados.length - 1 - i; j++) {
			if (compilados[j].prioridad < compilados[j + 1].prioridad) {
				let temp = compilados[j];
				compilados[j] = compilados[j + 1];
				compilados[j + 1] = temp;
			}
		}
	}
	
	return compilados;
}

function calcularVentanaGlobalMs(perfiles) {
	let maxMs = TIEMPO_DETECCION_DESCONOCIDO_MS;
	
	print("[COMPILADOR] Perfiles activos (" + perfiles.length + "):");
	for (let i = 0; i < perfiles.length; i++) {
		let p = perfiles[i];
		print("[COMPILADOR]   -> [" + p.codigo + "] '" + p.id + "' (" + p.tipo + ", prio=" + p.prioridad +
		"): ventana=[" + (p.ventanaMinMs / 1000) + "s.." + (p.ventanaMaxMs / 1000) +
		"s], salida=" + (p.tiempoSalidaMs / 1000) + "s, subestados=" + p.subestados.length +
		", hist=" + p.histeresisSubestadoW + "W.");
		
		if (p.ventanaMaxMs > maxMs) maxMs = p.ventanaMaxMs;
		if (p.tiempoSalidaMs > maxMs) maxMs = p.tiempoSalidaMs;
	}
	
	print("[COMPILADOR] Ventana global de retencion: " + (maxMs / 1000) + "s.");
	return maxMs;
}

// ============================================================================
// 3. PERSISTENCIA EN KVS, MIGRACIÓN INICIAL Y CLUSTERING 1D
// ============================================================================

function serializarPerfilParaKVS(u) {
	return JSON.stringify({
		id: u.id,
		nombre: u.nombre,
		tipo: u.tipo,
		minW: u.consumo.minW,
		maxW: u.consumo.maxW,
		picoMinW: u.consumo.picoMinW || u.consumo.minW,
		ciclo: u.cicloCargaNocturno ? 1 : 0,
		niveles: u.niveles || []
	});
}

function deserializarPerfilDesdeKVS(rawStr) {
	if (!rawStr || rawStr.charAt(0) !== "{") return null;
	let obj = JSON.parse(rawStr);
	if (!obj || !obj.id || typeof obj.minW !== "number") return null;
	return {
		id: obj.id,
		nombre: obj.nombre || obj.id,
		tipo: obj.tipo || "CONTINUO",
		consumo: { minW: obj.minW, maxW: obj.maxW, picoMinW: obj.picoMinW },
		cicloCargaNocturno: obj.ciclo === 1,
		niveles: obj.niveles || []
	};
}

function guardarPerfilEnKVS(perfilCrudo, listaIdsActual, callback) {
	let jsonStr = serializarPerfilParaKVS(perfilCrudo);
	if (jsonStr.length > 250) {
		print("ERROR [KVS]: Perfil '" + perfilCrudo.id + "' supera 250 bytes (" + jsonStr.length + ").");
		if (callback) callback();
		return;
	}
	
	let existeEnIndice = false;
	for (let i = 0; i < listaIdsActual.length; i++) {
		if (listaIdsActual[i] === perfilCrudo.id) {
			existeEnIndice = true;
			break;
		}
	}
	if (!existeEnIndice) {
		listaIdsActual.push(perfilCrudo.id);
	}
	
	Shelly.call("KVS.Set", { key: KVS_PREFIJO_DEV + perfilCrudo.id, value: jsonStr }, function() {
		Shelly.call("KVS.Set", { key: KVS_KEY_INDEX, value: JSON.stringify(listaIdsActual) }, function() {
			print("[KVS] Guardado '" + KVS_PREFIJO_DEV + perfilCrudo.id + "': " + jsonStr);
			if (callback) callback();
		});
	});
}

// Lee todos los perfiles de KVS y migra los semilla si aún no existen
function sincronizarPerfilesConKVS(onListo) {
	Shelly.call("KVS.GetMany", { match: "dev_*" }, function(res, err) {
		let items = (err === 0 && res && res.items) ? res.items : {};
		let indiceIds = [];
		
		if (items[KVS_KEY_INDEX] && items[KVS_KEY_INDEX].value) {
			let parsedIdx = JSON.parse(items[KVS_KEY_INDEX].value);
			if (parsedIdx && parsedIdx.length) indiceIds = parsedIdx;
		}
		
		let listaFinalCruda = [];
		let idsCargados = {};
		
		// 1. Cargar los perfiles ya existentes en KVS respetando el orden de dev_index
		for (let i = 0; i < indiceIds.length; i++) {
			let idDev = indiceIds[i];
			let clave = KVS_PREFIJO_DEV + idDev;
			if (items[clave] && items[clave].value) {
				let pObj = deserializarPerfilDesdeKVS(items[clave].value);
				if (pObj) {
					listaFinalCruda.push(pObj);
					idsCargados[idDev] = true;
				}
			}
		}
		
		// 2. Detectar perfiles semilla que falten en KVS para migrarlos
		let pendientesMigrar = [];
		for (let j = 0; j < PERFILES_SEMILLA.length; j++) {
			let sem = PERFILES_SEMILLA[j];
			if (!idsCargados[sem.id]) {
				pendientesMigrar.push(sem);
				listaFinalCruda.push(sem);
			}
		}
		
		function migrarSiguiente(idx) {
			if (idx >= pendientesMigrar.length) {
				perfilesCrudosKVS = listaFinalCruda;
				PERFILES_CARGA = compilarPerfiles(perfilesCrudosKVS);
				VENTANA_GLOBAL_MS = calcularVentanaGlobalMs(PERFILES_CARGA);
				if (onListo) onListo();
				return;
			}
			print("[MIGRACION] Migrando perfil semilla '" + pendientesMigrar[idx].id + "' a KVS...");
			guardarPerfilEnKVS(pendientesMigrar[idx], indiceIds, function() {
				migrarSiguiente(idx + 1);
			});
		}
		
		migrarSiguiente(0);
	});
}

// Algoritmo de Clustering 1D para descubrir niveles internos sin intervención humana
function ejecutarClustering1D(muestras, minGlobalW, maxGlobalW) {
	if (!muestras || muestras.length < 4) return [];
	
	let ord = [];
	for (let i = 0; i < muestras.length; i++) ord.push(muestras[i]);
	for (let i = 0; i < ord.length - 1; i++) {
		for (let j = 0; j < ord.length - 1 - i; j++) {
			if (ord[j] > ord[j + 1]) {
				let tmp = ord[j];
				ord[j] = ord[j + 1];
				ord[j + 1] = tmp;
			}
		}
	}
	
	let fronteras = [minGlobalW];
	let inicioCluster = 0;
	
	for (let i = 1; i < ord.length; i++) {
		let salto = ord[i] - ord[i - 1];
		let tamAnterior = i - inicioCluster;
		let tamRestante = ord.length - i;
		
		if (salto >= SALTO_MINIMO_CLUSTER_W && tamAnterior >= 2 && tamRestante >= 2) {
			let puntoMedio = Math.round(((ord[i - 1] + ord[i]) / 2) * 10) / 10;
			fronteras.push(puntoMedio);
			inicioCluster = i;
		}
	}
	
	if (fronteras.length < 2) return [];
	fronteras.push(maxGlobalW);
	return fronteras;
}

function finalizarAprendizajeDispositivo() {
	if (muestrasAprendizaje.length === 0) return;
	
	let minMuestra = 9999;
	let maxMuestra = 0;
	for (let i = 0; i < muestrasAprendizaje.length; i++) {
		if (muestrasAprendizaje[i] < minMuestra) minMuestra = muestrasAprendizaje[i];
		if (muestrasAprendizaje[i] > maxMuestra) maxMuestra = muestrasAprendizaje[i];
	}
	
	let tipoDetectado = aprendizajeHuboCeros ? "PULSANTE" : "CONTINUO";
	let minSeguroW = Math.max(2.0, Math.round(minMuestra * 0.75 * 10) / 10);
	let maxSeguroW = Math.round(Math.max(maxMuestra * 1.30, aprendizajePicoMax * 1.15) * 10) / 10;
	let nivelesCluster = ejecutarClustering1D(muestrasAprendizaje, minSeguroW, maxSeguroW);
	
	let nuevoCodigo = ESTADO_BASE_PERFILES + perfilesCrudosKVS.length;
	let nuevoPerfil = {
		id: "DEV_" + nuevoCodigo,
		nombre: "Dispositivo " + nuevoCodigo,
		tipo: tipoDetectado,
		consumo: {
			minW: minSeguroW,
			maxW: maxSeguroW,
			picoMinW: aprendizajeHuboCeros ? Math.max(20.0, Math.round(aprendizajePicoMax * 0.6)) : minSeguroW
		},
		cicloCargaNocturno: false,
		niveles: nivelesCluster
	};
	
	muestrasAprendizaje = [];
	aprendizajeHuboCeros = false;
	aprendizajePicoMax = 0;
	
	let indiceIds = [];
	for (let k = 0; k < perfilesCrudosKVS.length; k++) {
		indiceIds.push(perfilesCrudosKVS[k].id);
	}
	
	perfilesCrudosKVS.push(nuevoPerfil);
	PERFILES_CARGA = compilarPerfiles(perfilesCrudosKVS);
	VENTANA_GLOBAL_MS = calcularVentanaGlobalMs(PERFILES_CARGA);
	
	guardarPerfilEnKVS(nuevoPerfil, indiceIds, function() {
		print("[APRENDIZAJE] Dispositivo '" + nuevoPerfil.id + "' consolidado en KVS (codigo=" + nuevoCodigo + ").");
	});
}

// ============================================================================
// 4. UTILIDADES DE ESTADO, RELOJ Y CODIFICACIÓN BINARIA
// ============================================================================

function obtenerPerfilPorCodigo(codigo) {
	for (let i = 0; i < PERFILES_CARGA.length; i++) {
		if (PERFILES_CARGA[i].codigo === codigo) return PERFILES_CARGA[i];
	}
	return null;
}

function nombreEstado(codigo) {
	if (codigo < ESTADO_BASE_PERFILES) {
		return NOMBRES_ESTADOS_BASE[codigo] || "INFO";
	}
	let p = obtenerPerfilPorCodigo(codigo);
	return p ? p.id : "INFO";
}

// Devuelve el uptime del Shelly en milisegundos.
// Se utiliza como reloj monotónico para medir intervalos.
function obtenerTiempoMonotonicoMs() {
	let sys = Shelly.getComponentStatus("sys") || {};
	return (sys.uptime || 0) * 1000;
}

// Devuelve { unix, h, m, texto } combinando reloj nativo ShellyOS y respaldo manual Android
function obtenerContextoTemporal() {
	let sys = Shelly.getComponentStatus("sys") || {};
	let unix = (typeof sys.unixtime === "number" && sys.unixtime > 1700000000)
    ? sys.unixtime
    : (desfaseRelojManual > 0 ? Math.floor(desfaseRelojManual + (sys.uptime || 0)) : 0);
	
	if (sys.time && sys.time.indexOf(":") !== -1) {
		let p = sys.time.split(":");
		return { unix: unix, h: parseInt(p[0], 10), m: parseInt(p[1], 10), texto: sys.time };
	}
	
	if (unix > 0) {
		let segDia = (unix + (OFFSET_ESPANA * 3600)) % 86400;
		let h = Math.floor(segDia / 3600);
		let m = Math.floor((segDia % 3600) / 60);
		let txt = (h < 10 ? "0" : "") + h + ":" + (m < 10 ? "0" : "") + m;
		return { unix: unix, h: h, m: m, texto: txt };
	}
	
	return { unix: 0, h: -1, m: -1, texto: "SIN_RELOJ" };
}

function formatearHora(totalMinutos) {
	let m = ((totalMinutos % 1440) + 1440) % 1440;
	let hh = Math.floor(m / 60);
	let mm = m % 60;
	return (hh < 10 ? "0" : "") + hh + ":" + (mm < 10 ? "0" : "") + mm;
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
	if (typeof valor !== "number" || !isFinite(valor) || valor < 0) return 65535;
	let resultado = Math.round(valor * factor);
	return resultado > 65534 ? 65534 : resultado;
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
// CONSTRUCCIÓN DEL MENSAJE PUSH V2
// ============================================================================
// Construye el payload normalizado del dispositivo.
//
// El número de secuencia se incrementa al construir el mensaje.
// Si se repite una emisión, se reutiliza exactamente el mismo payload.
function construirMensajePush(tipoMensaje, sw) {
	let datos = [];
	let tiempo = obtenerContextoTemporal();
	let releActivo = sw && sw.output === true ? 1 : 0;
	
	let potencia = codificarMedida(sw ? sw.apower : null, 10);
	let tension = codificarMedida(sw ? sw.voltage : null, 10);
	let corriente = codificarMedida(sw ? sw.current : null, 1000);
	
	let flags = 0;
	if (potencia !== 65535) flags |= PUSH_FLAG_POWER;
	if (tension !== 65535) flags |= PUSH_FLAG_VOLTAGE;
	if (corriente !== 65535) flags |= PUSH_FLAG_CURRENT;
	if (tiempo.unix > 0) flags |= PUSH_FLAG_TIMESTAMP;
	
	secuenciaPush = (secuenciaPush + 1) & 0xFFFF;
	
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
	agregarUint32(datos, tiempo.unix);
	// Estado, relé y flags.
	datos.push(estadoActual);
	datos.push(releActivo);
	datos.push(flags);
	// Magnitudes.
	agregarUint16(datos, potencia);
	agregarUint16(datos, tension);
	agregarUint16(datos, corriente);
	
	print("[PUSH] Construido: tipo=" + tipoMensaje +
	", sesion=" + sesionPush +
	", secuencia=" + secuenciaPush +
	", estado=" + nombreEstado(estadoActual) +
	(subestadoActual ? " (" + subestadoActual + ")" : ""));
	
	return bytesACadena(datos);
}

// ============================================================================
// 5. GESTIÓN DE SILENCIO BLE (HEARTBEAT) Y COLA DE EMISIÓN
// ============================================================================

function reiniciarTemporizadorSilencio() {
	if (heartbeatTimer !== null) {
		Timer.clear(heartbeatTimer);
		heartbeatTimer = null;
	}
	
	heartbeatTimer = Timer.set(HEARTBEAT_MAX_SILENCIO_MS, false, function() {
		heartbeatTimer = null;
		
		// Si ya hay un evento o muestra emitiéndose, o un heartbeat en cola, no duplicar
		if (colaBLE.length > 0 || heartbeatEnCola) {
			print("[HEARTBEAT] Plazo cumplido pero cola BLE ocupada (pendientes=" + colaBLE.length + ").");
			return;
		}
		
		let ahora = obtenerTiempoMonotonicoMs();
		let silencioRealSec = ((ahora - ultimoPushMs) / 1000).toFixed(1);
		print("[HEARTBEAT] Plazo de silencio alcanzado (" + silencioRealSec + "s). Encolando heartbeat.");
		
		let sw = Shelly.getComponentStatus("switch:0");
		heartbeatEnCola = true;
		emitirMensajePush(PUSH_HEARTBEAT, sw, false, true);
	});
}

function cancelarHeartbeatPendienteEnCola() {
	if (!heartbeatEnCola) return;
	for (let i = colaBLE.length - 1; i >= 0; i--) {
		// No cancelar el índice 0 si ya se está emitiendo (fase === 1)
		if (colaBLE[i].esHeartbeat && !(i === 0 && colaBLE[i].fase === 1)) {
			colaBLE.splice(i, 1);
			heartbeatEnCola = false;
			print("[HEARTBEAT] Cancelado en cola por llegada de evento/muestra prioritaria.");
		}
	}
}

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
	if (advTimer !== null || colaBLE.length === 0) return;
	
	let mensaje = colaBLE[0];
	let esRepeticion = mensaje.fase === 1;
	
	if (typeof BLE === "undefined" || typeof BLE.AdvBuilder === "undefined") {
		print("ERROR: API BLE no disponible.");
		return;
	}
	
	BLE.AdvBuilder.reset();
	if (!BLE.AdvBuilder.addShellyManufacturerData(mensaje.payload)) {
		print("ERROR: No se pudo construir Manufacturer Data.");
		if (mensaje.esHeartbeat) heartbeatEnCola = false;
		// Retirar el mensaje que no se ha podido construir.
		colaBLE.splice(0, 1);
		
		// Continuar con el siguiente mensaje pendiente.
		advTimer = Timer.set(1000, false, function() {
			advTimer = null;
			procesarColaBLE();
		});
		return;
	}
	
	let secuenciaMensaje = (mensaje.payload.charCodeAt(6) << 8) | mensaje.payload.charCodeAt(7);
	if (esRepeticion) {
	print("[BLE] Repitiendo mensaje. Secuencia=" + secuenciaMensaje);
	} else {
		print("[BLE] Emitiendo: secuencia=" + secuenciaMensaje + " (cola=" + colaBLE.length + ")");
	}
	
	let aceptado = BLE.advertiseOnce(BLE.AdvBuilder.build());
	if (!aceptado) {
		print("ERROR: Shelly ha rechazado el anuncio BLE. Reintentando en 1s...");
		
		// Mantener el mensaje pendiente y volver a intentarlo.
		advTimer = Timer.set(1000, false, function() {
			advTimer = null;
			procesarColaBLE();
		});
		return;
	}
	
	// Emisión aceptada: actualizar referencia temporal y reiniciar plazo de silencio
	let ahora = obtenerTiempoMonotonicoMs();
	let silencioTranscurrido = ultimoPushMs > 0 ? ((ahora - ultimoPushMs) / 1000).toFixed(1) : "0.0";
	
	if (mensaje.esHeartbeat) {
	print("[HEARTBEAT] ACEPTADO tras " + silencioTranscurrido + "s de silencio real.");
	} else {
		print("[BLE] Resultado emision: ACEPTADO (silencio previo=" + silencioTranscurrido + "s)");
	}
	
	ultimoPushMs = ahora;
	reiniciarTemporizadorSilencio();
	
	// Primera emisión de un mensaje que requiere repetición.
	if (!esRepeticion && mensaje.repetir) {
	mensaje.fase = 1;
	} else {
		// El mensaje ya se ha emitido todas las veces necesarias.
		if (mensaje.esHeartbeat) heartbeatEnCola = false;
		colaBLE.splice(0, 1);
	}
	
	// Esperar a que termine el anuncio antes de procesar el siguiente.
	advTimer = Timer.set(REPETICION_ADV_MS, false, function() {
		advTimer = null;
		procesarColaBLE();
	});
}

// Incorpora un mensaje Push a la cola de emisiones BLE.
//
// Si no hay ninguna emisión pendiente, comienza inmediatamente.
// Si existe una emisión en curso, espera su turno.

function emitirMensajePush(tipoMensaje, sw, repetir, esHeartbeat) {
	if (typeof BLE === "undefined" || typeof BLE.AdvBuilder === "undefined") {
		print("ERROR: API BLE no disponible.");
		return;
	}
	if (!esHeartbeat) {
		cancelarHeartbeatPendienteEnCola();
	}
	let payload = construirMensajePush(tipoMensaje, sw);
	colaBLE.push({
		payload: payload,
		repetir: repetir === true,
		fase: 0,
		esHeartbeat: esHeartbeat === true
	});
	procesarColaBLE();
}

// ============================================================================
// 6. REGISTRO, RELÉ (CON AUTO-RECONEXIÓN NATIVA) Y CICLO NOCTURNO
// ============================================================================

// Registra un evento relevante.
//
// Los eventos se conservan en KVS.
// Las muestras periódicas no pasan por esta función, evitando escrituras
// persistentes cada 10 segundos.

function guardarLogKVS(linea) {
	Shelly.call("KVS.Get", { key: KVS_KEY_LOG }, function(res, err_code) {
		let actual = (err_code === 0 && res && res.value) ? res.value : "";
		let nuevo = actual ? (actual + "\n" + linea) : linea;
		while (nuevo.length > 240) {
			let salto = nuevo.indexOf("\n");
			nuevo = (salto !== -1) ? nuevo.slice(salto + 1) : nuevo.slice(nuevo.length - 240);
		}
		Shelly.call("KVS.Set", { key: KVS_KEY_LOG, value: nuevo });
	});
}

// Actualiza estadoActual, escribe en el componente virtual unificado (text:200) y emite Push
function cambiarEstadoYRegistrar(nuevoEstado, texto, tipoMensaje) {
	if (typeof nuevoEstado === "number") {
		estadoActual = nuevoEstado;
	}
	
	let tiempo = obtenerContextoTemporal();
	let linea = "[" + tiempo.texto + "] " + texto;
	print(linea);
	
	if (vcEstadoEvento) {
		let resumenVC = nombreEstado(estadoActual) +
		(subestadoActual ? ":" + subestadoActual : "") +
		" | " + linea;
		vcEstadoEvento.setValue(resumenVC.slice(0, 250));
	}
	
	let tipo = (tipoMensaje === undefined || tipoMensaje === null) ? PUSH_EVENT : tipoMensaje;
	let sw = Shelly.getComponentStatus("switch:0");
	emitirMensajePush(tipo, sw, true, false);
	guardarLogKVS(linea);
}

function limpiarEvaluacionDiferida() {
	if (evaluacionDiferidaTimer !== null) {
		Timer.clear(evaluacionDiferidaTimer);
		evaluacionDiferidaTimer = null;
	}
}

function programarEvaluacionDiferida(delayMs) {
	limpiarEvaluacionDiferida();
	evaluacionDiferidaTimer = Timer.set(delayMs, false, function() {
		evaluacionDiferidaTimer = null;
		let sw = Shelly.getComponentStatus("switch:0");
		if (!sw || !sw.output) return;
		let w = (typeof sw.apower === "number" && isFinite(sw.apower)) ? sw.apower : 0;
		print("[EVENTO-TIMER] Reevaluacion diferida tras " + (delayMs / 1000).toFixed(1) + "s (W actual=" + w.toFixed(1) + "W).");
		evaluarClasificacionPorEventos(w, false);
	});
}

// ============================================================================
// DETECCIÓN DE CAMBIOS DEL RELÉ
// ============================================================================

function procesarEstadoRele(output) {
	if (typeof output !== "boolean") return;
	let ahora = obtenerTiempoMonotonicoMs();
	
	if (!output) {
		if (corteAutomaticoActivo) return;
		if (estadoActual !== ESTADO_APAGADO) {
			if (estadoActual === ESTADO_DESCONOCIDO) {
				finalizarAprendizajeDispositivo();
			}
			cancelarTemporizadorCorte(null);
			limpiarEvaluacionDiferida();
			historialEventosW = [];
			inicioConsumoSinIdentificarMs = 0;
			subestadoActual = "";
			print("[RELE] Transicion detectada: ENCENDIDO -> APAGADO");
			cambiarEstadoYRegistrar(ESTADO_APAGADO, "Enchufe APAGADO.");
		}
		return;
	}
	
	if (corteAutomaticoActivo) {
		corteAutomaticoActivo = false;
		subestadoActual = "";
		inicioSesionEncendidoMs = ahora;
		inicioVentanaElasticaMs = ahora;
		inicioConsumoSinIdentificarMs = 0;
		historialEventosW = [{ t: ahora, w: 0 }];
		print("[CORTE] Reconexion automatica por firmware completada.");
		cambiarEstadoYRegistrar(ESTADO_INACTIVO, "ENCHUFE REACTIVADO.");
		return;
	}
	
	if (estadoActual === ESTADO_APAGADO) {
		subestadoActual = "";
		inicioSesionEncendidoMs = ahora;
		inicioVentanaElasticaMs = ahora;
		inicioConsumoSinIdentificarMs = 0;
		historialEventosW = [{ t: ahora, w: 0 }];
		print("[RELE] Transicion detectada: APAGADO -> ENCENDIDO");
		cambiarEstadoYRegistrar(ESTADO_INACTIVO, "Enchufe ENCENDIDO.");
	}
}

// ============================================================================
// CONTROL DEL TEMPORIZADOR DE CORTE
// ============================================================================
function cancelarTemporizadorCorte(motivo) {
	if (pulsoTimer !== null) {
		Timer.clear(pulsoTimer);
		pulsoTimer = null;
		if (motivo) {
			cambiarEstadoYRegistrar(ESTADO_INACTIVO, motivo);
		}
	}
}

function programarPulsoReconexion(nombrePerfil, watiosActuales) {
	if (pulsoTimer !== null) return;
	let tiempo = obtenerContextoTemporal();
	let esperaMin = 240;
	let infoHora = "sin reloj (respaldo 4h)";
	
	if (tiempo.h >= 0) {
		let ahoraMin = tiempo.h * 60 + tiempo.m;
		let objetivoMin = HORA_FIN * 60 + MIN_FIN;
		let faltan = objetivoMin - ahoraMin;
		if (faltan <= 30) faltan += 1440;
		esperaMin = Math.min(570, Math.max(1, Math.floor(faltan * 0.75) - 15));
		infoHora = "corte a las " + formatearHora(ahoraMin + esperaMin) + " (" + esperaMin + "m)";
	}
	
	subestadoActual = "";
	cambiarEstadoYRegistrar(ESTADO_ESPERA_CORTE, "FIN " + nombrePerfil + " (" + watiosActuales + "W). " + infoHora);
	
	pulsoTimer = Timer.set(esperaMin * 60000, false, function() {
		pulsoTimer = null;
		corteAutomaticoActivo = true;
		historialEventosW = [];
		cambiarEstadoYRegistrar(ESTADO_CORTE_ACTIVO, "CORTE 15s iniciando (toggle_after nativo)...");
		print("[CORTE] Solicitando apagado con auto-reconexion nativa en 15s.");
		Shelly.call("Switch.Set", { id: 0, on: false, toggle_after: 15 });
	});
}

// ============================================================================
// 7. MOTOR DE INTEGRACIÓN TEMPORAL Y CLASIFICACIÓN
// ============================================================================

function registrarEventoPotencia(ahoraMs, w) {
	// Evitar duplicar eventos consecutivos en reposo (< 1W) para conservar el instante exacto de caída a cero
	if (historialEventosW.length > 0) {
		let ultimo = historialEventosW[historialEventosW.length - 1];
		if (ultimo.w < UMBRAL_CARGA_ACTIVA_W && w < UMBRAL_CARGA_ACTIVA_W) {
			return;
		}
	}
	
	historialEventosW.push({ t: ahoraMs, w: w });
	
	// Purgar eventos anteriores a (ahora - VENTANA_GLOBAL_MS), conservando siempre 1 punto ancla previo
	let limiteCorteMs = ahoraMs - VENTANA_GLOBAL_MS;
	while (historialEventosW.length > 2 && historialEventosW[1].t <= limiteCorteMs) {
		historialEventosW.splice(0, 1);
	}
}

// Calcula la potencia media ponderada por tiempo, el pico y si hubo ceros en [ahora - ventanaMs, ahora]
function integrarVentanaTemporal(ahoraMs, ventanaMs) {
	if ((ahoraMs - inicioSesionEncendidoMs) < ventanaMs) {
		return null; // Aún no ha transcurrido suficiente tiempo desde el encendido del relé
	}
	if (historialEventosW.length === 0) return null;
	
	let inicioVentana = ahoraMs - ventanaMs;
	let energiaWms = 0;
	let pico = 0;
	let huboCeros = false;
	
	for (let i = 0; i < historialEventosW.length; i++) {
		let ev = historialEventosW[i];
		let tInicioTramo = ev.t < inicioVentana ? inicioVentana : ev.t;
		let tFinTramo = (i + 1 < historialEventosW.length) ? historialEventosW[i + 1].t : ahoraMs;
		
		if (tFinTramo <= inicioVentana) continue;
		
		let duracionMs = tFinTramo - tInicioTramo;
		if (duracionMs > 0) {
			energiaWms += ev.w * duracionMs;
			if (ev.w > pico) pico = ev.w;
			if (ev.w < UMBRAL_CARGA_ACTIVA_W) huboCeros = true;
		}
	}
	
	return {
		media: energiaWms / ventanaMs,
		pico: pico,
		huboCeros: huboCeros
	};
}

function evaluarSubestado(perfil, mediaW) {
	if (!perfil.subestados || perfil.subestados.length === 0) return "";
	let hist = perfil.histeresisSubestadoW || 0;
	
	if (estadoActual === perfil.codigo && subestadoActual !== "") {
		for (let i = 0; i < perfil.subestados.length; i++) {
			let actual = perfil.subestados[i];
			if (actual.nombre === subestadoActual) {
				if (mediaW >= (actual.minMediaW - hist) && mediaW < (actual.maxMediaW + hist)) {
					return subestadoActual;
				}
				break;
			}
		}
	}
	
	for (let i = 0; i < perfil.subestados.length; i++) {
		let sub = perfil.subestados[i];
		if (mediaW >= sub.minMediaW && mediaW < sub.maxMediaW) {
			return sub.nombre;
		}
	}
	return "";
}

function registrarMuestraAprendizaje(stats) {
	if (!stats) return;
	if (stats.huboCeros) aprendizajeHuboCeros = true;
	if (stats.pico > aprendizajePicoMax) aprendizajePicoMax = stats.pico;
	
	if (muestrasAprendizaje.length < MAX_MUESTRAS_APRENDIZAJE) {
		muestrasAprendizaje.push(Math.round(stats.media * 10) / 10);
	}
}

function evaluarClasificacionPorEventos(w, esDisparoNuevo) {
	let ahora = obtenerTiempoMonotonicoMs();
	if (esDisparoNuevo) {
		registrarEventoPotencia(ahora, w);
	}
	
	// Control de inicio de actividad para detectar dispositivos no registrados
	if (w >= UMBRAL_CARGA_ACTIVA_W && inicioConsumoSinIdentificarMs === 0) {
		inicioConsumoSinIdentificarMs = ahora;
	}
	
	let perfilDetectado = null;
	let subestadoDetectado = "";
	let statsDetectadas = null;
	let ventanaUsadaMs = 0;
	let tiempoMinimoPendienteMs = null;
	
	for (let i = 0; i < PERFILES_CARGA.length; i++) {
		let p = PERFILES_CARGA[i];
		
		let anclaTiempo = Math.max(inicioSesionEncendidoMs, inicioVentanaElasticaMs);
		let tiempoDisponibleMs = ahora - anclaTiempo;
		
		if (tiempoDisponibleMs < p.ventanaMinMs) {
			let restante = p.ventanaMinMs - tiempoDisponibleMs;
			if (tiempoMinimoPendienteMs === null || restante < tiempoMinimoPendienteMs) {
				tiempoMinimoPendienteMs = restante;
			}
			continue;
		}
		
		// Crecimiento monotónico de la ventana desde ventanaMinMs hasta ventanaMaxMs (sin contracciones por pulso)
		let ventanaEfectivaMs = Math.min(p.ventanaMaxMs, tiempoDisponibleMs);
		let stats = integrarVentanaTemporal(ahora, ventanaEfectivaMs);
		if (!stats) continue;
		
		if (!p.permiteCeros && stats.huboCeros) continue;
		if (stats.pico < p.picoMinW) continue;
		if (stats.media < p.mediaMinW || stats.media > p.mediaMaxW) continue;
		
		perfilDetectado = p;
		statsDetectadas = stats;
		ventanaUsadaMs = ventanaEfectivaMs;
		subestadoDetectado = evaluarSubestado(p, stats.media);
		break;
	}
	
	// CASO 1: Perfil conocido identificado
	if (perfilDetectado !== null) {
		inicioConsumoSinIdentificarMs = 0;
		
		if (estadoActual === ESTADO_ESPERA_CORTE) {
			cancelarTemporizadorCorte(
			perfilDetectado.cicloCargaNocturno ? ("Carga manual (" + w + "W): corte cancelado.") : null
			);
		}
		
		// Para cargas PULSANTE ya activas: solo actualizar subestado en el flanco de subida del pulso
		// (evita el diente de sierra entre el final del pulso y el final de la pausa)
		let permiteActualizarSubestado = true;
		if (perfilDetectado.permiteCeros && estadoActual === perfilDetectado.codigo && subestadoActual !== "") {
			let evPrevio = (historialEventosW.length >= 2) ? historialEventosW[historialEventosW.length - 2] : null;
			let esFlancoSubida = esDisparoNuevo && (w >= perfilDetectado.picoMinW) &&
			(!evPrevio || evPrevio.w < perfilDetectado.picoMinW);
			if (!esFlancoSubida) {
				permiteActualizarSubestado = false;
			}
		}
		
		let nuevoSubestado = permiteActualizarSubestado ? subestadoDetectado : subestadoActual;
		
		if (estadoActual !== perfilDetectado.codigo || subestadoActual !== nuevoSubestado) {
			subestadoActual = nuevoSubestado;
			let etiquetaSub = subestadoActual ? " [" + subestadoActual + "]" : "";
			cambiarEstadoYRegistrar(
			perfilDetectado.codigo,
			perfilDetectado.nombre + etiquetaSub +
			" activo (media " + statsDetectadas.media.toFixed(1) + "W, pico " + statsDetectadas.pico.toFixed(1) +
			"W, ventana " + Math.round(ventanaUsadaMs / 1000) + "s)."
			);
		}
		
		if (perfilDetectado.permiteCeros) {
			programarEvaluacionDiferida(perfilDetectado.tiempoSalidaMs);
		}
		return;
	}
	
	// CASO 2: Comprobar salida de perfil activo o de carga desconocida
	let ultimoEv = historialEventosW[historialEventosW.length - 1];
	let tiempoEnCeroMs = (ultimoEv && ultimoEv.w < UMBRAL_CARGA_ACTIVA_W) ? (ahora - ultimoEv.t) : 0;
	
	let perfilActivoAnterior = obtenerPerfilPorCodigo(estadoActual);
	if (perfilActivoAnterior !== null) {
		if (w < UMBRAL_CARGA_ACTIVA_W && tiempoEnCeroMs >= (perfilActivoAnterior.tiempoSalidaMs - 150)) {
			subestadoActual = "";
			inicioVentanaElasticaMs = ahora;
			inicioConsumoSinIdentificarMs = 0;
			if (perfilActivoAnterior.cicloCargaNocturno) {
			programarPulsoReconexion(perfilActivoAnterior.nombre, w);
			} else {
				cambiarEstadoYRegistrar(
				ESTADO_INACTIVO,
				perfilActivoAnterior.nombre + " apagado o desconectado (" +
				(perfilActivoAnterior.tiempoSalidaMs / 1000) + "s sin consumo)."
				);
			}
		return;
		} else if (w < UMBRAL_CARGA_ACTIVA_W) {
			let restanteSalidaMs = Math.max(200, perfilActivoAnterior.tiempoSalidaMs - tiempoEnCeroMs);
			print("[SALIDA] En reposo (" + (tiempoEnCeroMs / 1000).toFixed(1) + "s / " +
            (perfilActivoAnterior.tiempoSalidaMs / 1000) + "s). Reevaluando en " +
            (restanteSalidaMs / 1000).toFixed(1) + "s.");
			programarEvaluacionDiferida(restanteSalidaMs);
			return;
		}
		} else if (estadoActual === ESTADO_DESCONOCIDO) {
			if (w < UMBRAL_CARGA_ACTIVA_W && tiempoEnCeroMs >= (TIEMPO_SALIDA_DESCONOCIDO_MS - 150)) {
				subestadoActual = "";
				inicioVentanaElasticaMs = ahora;
				inicioConsumoSinIdentificarMs = 0;
				finalizarAprendizajeDispositivo();
				cambiarEstadoYRegistrar(ESTADO_INACTIVO, "Dispositivo aprendido y guardado en KVS.");
			return;
			} else if (w < UMBRAL_CARGA_ACTIVA_W) {
				programarEvaluacionDiferida(Math.max(200, TIEMPO_SALIDA_DESCONOCIDO_MS - tiempoEnCeroMs));
			return;
			} else {
				// Sigue activo mientras está en aprendizaje: recolectar muestra de ciclo
				let statsCiclo = integrarVentanaTemporal(ahora, VENTANA_BASE_MS);
				registrarMuestraAprendizaje(statsCiclo);
			}
		}
		
		// CASO 3: Ningún perfil coincide y llevamos >= 60s con consumo -> entrar en modo DESCONOCIDO / Aprendizaje
		if (inicioConsumoSinIdentificarMs > 0 && (estadoActual === ESTADO_INACTIVO || estadoActual === ESTADO_ESPERA_CORTE)) {
			if (w < UMBRAL_CARGA_ACTIVA_W && tiempoEnCeroMs > TIEMPO_SALIDA_DESCONOCIDO_MS) {
				inicioConsumoSinIdentificarMs = 0;
				return;
			}
			
			let tiempoSinIdentificarMs = ahora - inicioConsumoSinIdentificarMs;
			if (tiempoSinIdentificarMs >= (TIEMPO_DETECCION_DESCONOCIDO_MS - 150)) {
				let statsDesc = integrarVentanaTemporal(ahora, TIEMPO_DETECCION_DESCONOCIDO_MS);
				if (statsDesc && statsDesc.pico >= UMBRAL_CARGA_ACTIVA_W) {
					subestadoActual = "";
					muestrasAprendizaje = [];
					aprendizajeHuboCeros = false;
					aprendizajePicoMax = 0;
					registrarMuestraAprendizaje(statsDesc);
					cambiarEstadoYRegistrar(
					ESTADO_DESCONOCIDO,
					"DESCONOCIDO detectado (media " + statsDesc.media.toFixed(1) +
					"W, pico " + statsDesc.pico.toFixed(1) + "W). Aprendiendo perfil..."
					);
					return;
				}
				} else {
					let faltaDescMs = TIEMPO_DETECCION_DESCONOCIDO_MS - tiempoSinIdentificarMs;
					if (tiempoMinimoPendienteMs === null || faltaDescMs < tiempoMinimoPendienteMs) {
						tiempoMinimoPendienteMs = faltaDescMs;
					}
				}
		}
		
		// CASO 4: Programar reevaluación cuando se cumpla la ventana pendiente
		if (tiempoMinimoPendienteMs !== null && tiempoMinimoPendienteMs > 0) {
			programarEvaluacionDiferida(tiempoMinimoPendienteMs + 200);
		}
}

// ============================================================================
// 8. SUSCRIPCIONES NATIVAS DEL FIRMWARE (STATUS + EVENTOS DE SEGURIDAD)
// ============================================================================

Shelly.addStatusHandler(function(event) {
	if (!event || !event.delta) return;
	
	// 1. Sincronización horaria desde Android
	if (event.component === VC_SYNC_HORA && typeof event.delta.value === "number") {
		let unixApp = event.delta.value;
		if (unixApp > 1700000000) {
			let sys = Shelly.getComponentStatus("sys") || {};
			desfaseRelojManual = unixApp - (sys.uptime || 0);
			cambiarEstadoYRegistrar(estadoActual, "Reloj sincronizado por App Android.");
		}
	}
	
	// 2. Conmutación inmediata del relé
	if (event.component === "switch:0" && typeof event.delta.output === "boolean") {
		procesarEstadoRele(event.delta.output);
	}
	
	// 3. Disparador nativo de cambio de potencia (delta.apower)
	if (event.component === "switch:0" && typeof event.delta.apower === "number") {
		let sw = Shelly.getComponentStatus("switch:0");
		if (!sw || !sw.output) return;
		
		let nuevaW = isFinite(event.delta.apower) ? event.delta.apower : 0;
		print("[DELTA-W] Evento nativo de potencia: " + nuevaW.toFixed(1) + "W (estado=" + nombreEstado(estadoActual) + ")");
		
		evaluarClasificacionPorEventos(nuevaW, true);
		
		if (nuevaW >= UMBRAL_CARGA_ACTIVA_W) {
			emitirMensajePush(PUSH_SAMPLE, sw, false, false);
		}
	}
});

// Suscripción a eventos de seguridad nativos (sobrecarga, sobretensión, sobretemperatura)
Shelly.addEventHandler(function(event) {
	if (!event || !event.info || !event.info.event) return;
	let ev = event.info.event;
	if (ev === "overpower" || ev === "overvoltage" || ev === "overtemp") {
		print("[SEGURIDAD] Alerta nativa del firmware: " + ev);
		cambiarEstadoYRegistrar(estadoActual, "ALERTA SEGURIDAD SHELLY: " + ev);
	}
});

// ============================================================================
// 9. STUBS DE INTEGRACIÓN CON TAREAS PROGRAMADAS (SCHEDULES)
// ============================================================================
// Permite consultar o inhibir temporalmente tareas creadas en la Web UI de Shelly.
// Se puede activar la lectura real de **tareas programadas (`Schedule.List`)** 
// para que el script respete o pause algún horario configurado en la web del Shelly,
// aplicando **reglas de interacción** entre tus horarios y las cargas.

let schedulesFirmwareCache = [];

function consultarSchedulesFirmware(callback) {
	// STUB: Descomentar y ampliar cuando se desee cruzar horarios con las tareas Web UI
	/*
	Shelly.call("Schedule.List", {}, function(res, err_code) {
    if (err_code === 0 && res && res.jobs) {
	schedulesFirmwareCache = res.jobs;
	print("[SCHEDULE] Tareas cargadas del firmware: " + schedulesFirmwareCache.length);
	if (callback) callback(schedulesFirmwareCache);
    }
	});
	*/
	if (callback) callback(schedulesFirmwareCache);
}

function gestionarInhibicionSchedule(idJob, habilitar) {
	// STUB: Permite pausar/reactivar una tarea nativa del Shelly según el estado de carga
	print("[SCHEDULE-STUB] Solicitud estado job=" + idJob + " -> enable=" + habilitar);
	/*
	Shelly.call("Schedule.Update", { id: idJob, enable: habilitar });
	*/
}

// ============================================================================
// 10. INICIALIZACIÓN ÚNICA DEL SISTEMA
// ============================================================================

let perfilesCrudosKVS = [];
let PERFILES_CARGA = [];
let VENTANA_GLOBAL_MS = 160000;

let vcEstadoEvento = Virtual.getHandle(VC_ESTADO_EVENTO);

// Estado global
let pulsoTimer = null;
let advTimer = null;
let heartbeatTimer = null;     // Temporizador dedicado al silencio máximo BLE
let evaluacionDiferidaTimer = null; // Temporizador único para confirmar ventanas sin polling continuo
let heartbeatEnCola = false;   // Evita encolar múltiples heartbeats

// Cola de mensajes Push
let colaBLE = [];
let desfaseRelojManual = 0;

// Historial de eventos de potencia: array de { t: timestampMonotonicoMs, w: potenciaW }
let historialEventosW = [];
let inicioSesionEncendidoMs = 0;
let inicioVentanaElasticaMs = 0;
let inicioConsumoSinIdentificarMs = 0;

let muestrasAprendizaje = [];
let aprendizajeHuboCeros = false;
let aprendizajePicoMax = 0;

let estadoActual = ESTADO_INACTIVO;
let subestadoActual = "";
let corteAutomaticoActivo = false;

// Estado de la comunicación Push.
let sesionPush = Math.floor(Math.random() * 65536);
let secuenciaPush = 0;
let ultimoPushMs = 0;
// Obtiene el estado real del relé y publica el mensaje de arranque.
// No se presupone que el dispositivo arranque encendido o apagado.

Timer.set(1000, false, function() {
	sincronizarPerfilesConKVS(function() {
		let sw = Shelly.getComponentStatus("switch:0");
		if (!sw) {
			print("ERROR: No se ha podido obtener switch:0 al arrancar.");
			return;
		}
		
		let ahora = obtenerTiempoMonotonicoMs();
		let wInicial = (sw.output && typeof sw.apower === "number" && isFinite(sw.apower)) ? sw.apower : 0;
		
		inicioSesionEncendidoMs = ahora;
		inicioVentanaElasticaMs = ahora;
		inicioConsumoSinIdentificarMs = 0;
		historialEventosW = [{ t: ahora, w: wInicial }];
		corteAutomaticoActivo = false;
		estadoActual = sw.output ? ESTADO_INACTIVO : ESTADO_APAGADO;
		ultimoPushMs = ahora;
		
		print("[INIT] Script Push v2 (KVS + Auto-Aprendizaje) iniciado");
		print("[INIT] Firma=XP, version=2, sesion=" + sesionPush);
		print("[INIT] Estado inicial: rele=" + (sw.output ? "ON" : "OFF") +
		", potencia=" + wInicial.toFixed(1) + "W" +
		", estado=" + nombreEstado(estadoActual));
		print("[INIT] Plazo maximo silencio BLE: " + (HEARTBEAT_MAX_SILENCIO_MS / 1000) + "s");
		
		consultarSchedulesFirmware(null);
		reiniciarTemporizadorSilencio();
		
		cambiarEstadoYRegistrar(
		estadoActual,
		"Script Push v2 iniciado. Relé: " +
		(sw.output ? "ENCENDIDO" : "APAGADO") +
		". Sesión: " + sesionPush,
		PUSH_STARTUP
		);
		
		if (sw.output && wInicial >= UMBRAL_CARGA_ACTIVA_W) {
			evaluarClasificacionPorEventos(wInicial, false);
		}
	});
});
