// ============================================================================
// BLE CONNECTOR - SHELLY PLUG M GEN3 (PUSH V2 + FUENTE ÚNICA + CLUSTERING 1D)
// ============================================================================

// --- 1. CONFIGURACIÓN ---
let VC_ESTADO_EVENTO = "text:200";
let VC_SYNC_HORA     = "number:201";
let KVS_PREFIJO_DEV  = "dev_";
let KVS_KEY_LOG      = "log_xiaomi";

let HORA_FIN      = 7;
let MIN_FIN       = 15;
let OFFSET_ESPANA = 1;

let UMBRAL_CARGA_ACTIVA_W        = 1.0;
let VENTANA_BASE_MS              = 45000;
let MUESTRAS_APRENDIZAJE_CLUSTER = 4;
let SALTO_MINIMO_CLUSTER_W       = 2.2;

let MAX_COLA_CRITICA_BLE         = 12;
let MAX_HISTORIAL_W              = 100;

let ARQUETIPOS = {
	PULSANTE: { prio: 20, multMin: 1.0,  multMax: 3.55, multSalida: 1.0  },
	VARIABLE: { prio: 15, multMin: 1.0,  multMax: 2.0,  multSalida: 0.45 },
	CONTINUO: { prio: 10, multMin: 0.67, multMax: 0.67, multSalida: 0.11 }
};

// --- Protocolo BLE Push V2 (21 bytes) ---
let PUSH_VERSION              = 2;
let PUSH_STARTUP              = 0;
let PUSH_EVENT                = 1;
let PUSH_SAMPLE               = 2;
let PUSH_HEARTBEAT            = 3;

let PUSH_FLAG_POWER           = 1;
let PUSH_FLAG_VOLTAGE         = 2;
let PUSH_FLAG_CURRENT         = 4;
let PUSH_FLAG_TIMESTAMP       = 8;

let HEARTBEAT_MAX_SILENCIO_MS = 115000;
let REPETICION_ADV_MS         = 3500;

// --- Estados base (los perfiles en KVS usan hash en rango 5..255) ---
let ESTADO_INACTIVO      = 0;
let ESTADO_APAGADO       = 1;
let ESTADO_ESPERA_CORTE  = 2;
let ESTADO_CORTE_ACTIVO  = 3;
let ESTADO_DESCONOCIDO   = 4;
let ESTADO_BASE_PERFILES = 5;

let NOMBRES_ESTADOS_BASE = ["INACTIVO", "APAGADO", "ESPERA_CORTE", "CORTE_ACTIVO", "DESCONOCIDO"];

let PERFILES_SEMILLA = [
	{
		id: "MANTA_PULSOS",
		nombre: "Manta/Pulsos",
		tipo: "PULSANTE",
		minW: 3.0,
		maxW: 150.0,
		picoMinW: 25.0,
		cicloNocturno: false,
		niveles: [3.0, 14.5, 17.5, 22.5, 150.0]
	},
	{
		id: "XIAOMI",
		nombre: "Cargador Xiaomi",
		tipo: "CONTINUO",
		minW: 3.0,
		maxW: 18.0,
		picoMinW: 3.0,
		cicloNocturno: true,
		niveles: []
	}
];

// --- 2. ESTADO GLOBAL ---
let dispositivoListo = false;
let PERFILES_CARGA = [];
let VENTANA_GLOBAL_MS = 160000;
let vcEstadoEvento = Virtual.getHandle(VC_ESTADO_EVENTO);

let pulsoTimer = null;
let advTimer = null;
let heartbeatTimer = null;
let evaluacionDiferidaTimer = null;
let heartbeatPendiente = false;
let cacheLogKVS = null;

let colaBLE = [];
let desfaseRelojManual = 0;

let historialEventosW = [];
let inicioSesionEncendidoMs = 0;
let inicioVentanaElasticaMs = 0;
let inicioConsumoSinIdentificarMs = 0;

let muestrasAprendizaje = [];
let aprendizajeMinGlobal = 99999;
let aprendizajePicoMax = 0;

let estadoActual = ESTADO_INACTIVO;
let subestadoActual = "";
let corteAutomaticoActivo = false;

let sesionPush = Math.floor(Math.random() * 65536);
let secuenciaPush = 0;
let ultimoPushMs = 0;
let ultimaWPublicadaBLE = -999;
let ultimoSampleEmitidoMs = 0;

let intentosTexto = 0;

// ============================================================================
// 3. PERFILES EN KVS (FORMATO TEXTO LEGIBLE SIN JSON NI DEV_INDEX)
// ============================================================================
function calcularCodigoId(id, usados) {
	let h = 0x5A;
	for (let i = 0; i < id.length; i++) {
		h = ((h << 5) - h + id.charCodeAt(i)) & 0xFF;
	}
	if (h < ESTADO_BASE_PERFILES) h += ESTADO_BASE_PERFILES;
	while (usados[h]) {
		h = (h + 1) & 0xFF;
		if (h < ESTADO_BASE_PERFILES) h = ESTADO_BASE_PERFILES;
	}
	usados[h] = true;
	return h;
}

function serializarPerfilKVS(p) {
	let nivStr = (p.niveles && p.niveles.length > 0) ? p.niveles.join(",") : "";
	return p.nombre + "|" + p.tipo + "|" + p.minW + "|" + p.maxW + "|" +
		p.picoMinW + "|" + (p.cicloNocturno ? "1" : "0") + "|" + nivStr;
}

function deserializarPerfilKVS(id, raw) {
	if (!raw || typeof raw !== "string") return null;
	let c = raw.split("|");
	if (c.length < 6) return null;
	let minW = parseFloat(c[2]);
	let maxW = parseFloat(c[3]);
	let picoMinW = parseFloat(c[4]);
	if (!isFinite(minW) || !isFinite(maxW)) return null;

	let niveles = [];
	if (c.length >= 7 && c[6] !== "") {
		let partesNiv = c[6].split(",");
		for (let i = 0; i < partesNiv.length; i++) {
			let v = parseFloat(partesNiv[i]);
			if (isFinite(v)) niveles.push(v);
		}
	}

	return {
		id: id,
		nombre: c[0] || id,
		tipo: c[1] || "CONTINUO",
		minW: minW,
		maxW: maxW,
		picoMinW: isFinite(picoMinW) ? picoMinW : minW,
		cicloNocturno: c[5] === "1",
		niveles: niveles
	};
}

function prepararPerfilesEnRAM(lista) {
	let codigosUsados = {};
	for (let i = 0; i < lista.length; i++) {
		let p = lista[i];
		let arq = ARQUETIPOS[p.tipo] || ARQUETIPOS.CONTINUO;
		p._codigo = calcularCodigoId(p.id, codigosUsados);
		p._prio = arq.prio;
		p._vMin = Math.round(VENTANA_BASE_MS * arq.multMin);
		p._vMax = Math.round(VENTANA_BASE_MS * arq.multMax);
		p._tSal = Math.round(VENTANA_BASE_MS * arq.multSalida);
		p._subs = [];
		p._hist = 0;

		if (p.niveles && p.niveles.length >= 2) {
			let escMin = 9999;
			for (let k = 0; k < p.niveles.length - 1; k++) {
				let a = p.niveles[k];
				let b = p.niveles[k + 1];
				if ((b - a) > 0 && (b - a) < escMin) escMin = b - a;
				p._subs.push({ nombre: "N" + (k + 1), min: a, max: b });
			}
			p._hist = Math.min(2.0, Math.round(escMin * 0.15 * 10) / 10);
		}
	}

	for (let i = 0; i < lista.length - 1; i++) {
		for (let j = 0; j < lista.length - 1 - i; j++) {
			if (lista[j]._prio < lista[j + 1]._prio) {
				let t = lista[j];
				lista[j] = lista[j + 1];
				lista[j + 1] = t;
			}
		}
	}

	let maxMs = VENTANA_BASE_MS;
	for (let i = 0; i < lista.length; i++) {
		if (lista[i]._vMax > maxMs) maxMs = lista[i]._vMax;
		if (lista[i]._tSal > maxMs) maxMs = lista[i]._tSal;
		print("[PERFIL] [0x" + lista[i]._codigo.toString(16) + "] " + lista[i].id + " (" + lista[i].tipo +
			") v=[" + (lista[i]._vMin / 1000) + ".." + (lista[i]._vMax / 1000) + "s]");
	}
	VENTANA_GLOBAL_MS = maxMs;
	return lista;
}

function guardarPerfilEnKVS(p, callback) {
	let val = serializarPerfilKVS(p);
	if (val.length > 250) {
		print("ERROR [KVS]: Perfil '" + p.id + "' supera 250 bytes.");
		if (callback) callback();
		return;
	}
	Shelly.call("KVS.Set", { key: KVS_PREFIJO_DEV + p.id, value: val }, function() {
		print("[KVS] Guardado " + KVS_PREFIJO_DEV + p.id + " = " + val);
		if (callback) callback();
	});
}

function cargarPerfilesDesdeKVS(onListo) {
	Shelly.call("KVS.GetMany", { match: "dev_*" }, function(res, err) {
		let items = (err === 0 && res && res.items) ? res.items : [];
		let lista = [];
		let cargados = {};

		for (let i = 0; i < items.length; i++) {
			let it = items[i];
			if (it.key && it.key.indexOf(KVS_PREFIJO_DEV) === 0 && it.value) {
				let id = it.key.slice(KVS_PREFIJO_DEV.length);
				let p = deserializarPerfilKVS(id, it.value);
				if (p) { lista.push(p); cargados[id] = true; }
			}
		}

		let pendientes = [];
		for (let i = 0; i < PERFILES_SEMILLA.length; i++) {
			if (!cargados[PERFILES_SEMILLA[i].id]) {
				pendientes.push(PERFILES_SEMILLA[i]);
				lista.push(PERFILES_SEMILLA[i]);
			}
		}

		function guardarSiguiente(idx) {
			if (idx >= pendientes.length) {
				PERFILES_CARGA = prepararPerfilesEnRAM(lista);
				if (onListo) onListo();
				return;
			}
			guardarPerfilEnKVS(pendientes[idx], function() { guardarSiguiente(idx + 1); });
		}
		guardarSiguiente(0);
	});
}

function onPerfilesRecargados() {
  print("[KVS] Perfiles recargados en RAM.");
	if (estadoActual >= ESTADO_BASE_PERFILES) {
		let pActivo = obtenerPerfilPorCodigo(estadoActual);
		if (pActivo) {
			cambiarEstadoYRegistrar(estadoActual, "Perfil actualizado en caliente: " + pActivo.nombre, PUSH_EVENT);
		} else {
			subestadoActual = "";
			cambiarEstadoYRegistrar(ESTADO_INACTIVO, "Perfil activo eliminado.", PUSH_EVENT);
		}
	}
}

// ============================================================================
// 4. CLUSTERING 1D Y AUTO-APRENDIZAJE (100% NATIVO mJS)
// ============================================================================
function ejecutarClustering1D(muestras, minGlobalW, maxGlobalW) {
	if (!muestras || muestras.length < MUESTRAS_APRENDIZAJE_CLUSTER) return [];

	let ord = muestras.slice(0);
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
		if ((ord[i] - ord[i - 1]) >= SALTO_MINIMO_CLUSTER_W &&
			(i - inicioCluster) >= 2 && (ord.length - i) >= 2) {
			fronteras.push(Math.round(((ord[i - 1] + ord[i]) / 2) * 10) / 10);
			inicioCluster = i;
		}
	}

	if (fronteras.length < 2) return [];
	fronteras.push(maxGlobalW);
	return fronteras;
}

function finalizarAprendizajeDispositivo() {
	if (muestrasAprendizaje.length === 0) return null;

	let minMuestra = 9999;
	let maxMuestra = 0;
	for (let i = 0; i < muestrasAprendizaje.length; i++) {
		if (muestrasAprendizaje[i] < minMuestra) minMuestra = muestrasAprendizaje[i];
		if (muestrasAprendizaje[i] > maxMuestra) maxMuestra = muestrasAprendizaje[i];
	}

	let esPulsante = (aprendizajeMinGlobal <= aprendizajePicoMax * 0.5);
	let minSeguroW = Math.max(2.0, Math.round(minMuestra * 0.75 * 10) / 10);
	let maxSeguroW = Math.round(Math.max(maxMuestra * 1.30, aprendizajePicoMax * 1.15) * 10) / 10;

	let numLibre = 1;
	let existe = true;
	while (existe) {
		existe = false;
		for (let i = 0; i < PERFILES_CARGA.length; i++) {
			if (PERFILES_CARGA[i].id === ("DEV_" + numLibre)) {
				existe = true;
				numLibre++;
				break;
			}
		}
	}

	let picoSeguroW = esPulsante
		? Math.max(20.0, Math.round(aprendizajePicoMax * 0.6 * 10) / 10)
		: Math.max(minSeguroW, Math.round(aprendizajePicoMax * 0.85 * 10) / 10);

	let nuevoPerfil = {
		id: "DEV_" + numLibre,
		nombre: "Dispositivo " + numLibre,
		tipo: esPulsante ? "PULSANTE" : "CONTINUO",
		minW: minSeguroW,
		maxW: maxSeguroW,
		picoMinW: picoSeguroW,
		cicloNocturno: false,
		niveles: ejecutarClustering1D(muestrasAprendizaje, minSeguroW, maxSeguroW)
	};

	muestrasAprendizaje = [];
	aprendizajeMinGlobal = 99999;
	aprendizajePicoMax = 0;

	PERFILES_CARGA.push(nuevoPerfil);
	PERFILES_CARGA = prepararPerfilesEnRAM(PERFILES_CARGA);
	guardarPerfilEnKVS(nuevoPerfil, function() {
		print("[APRENDIZAJE] Perfil '" + nuevoPerfil.id + "' guardado en KVS.");
	});
	return nuevoPerfil;
}
// ============================================================================
// 5. RELOJ MONOTÓNICO Y PROTOCOLO BINARIO PUSH V2
// ============================================================================
function obtenerPerfilPorCodigo(codigo) {
	for (let i = 0; i < PERFILES_CARGA.length; i++) {
		if (PERFILES_CARGA[i]._codigo === codigo) return PERFILES_CARGA[i];
	}
	return null;
}

function nombreEstado(codigo) {
	if (codigo < ESTADO_BASE_PERFILES) return NOMBRES_ESTADOS_BASE[codigo] || "INFO";
	let p = obtenerPerfilPorCodigo(codigo);
	return p ? p.id : "INFO";
}

function obtenerTiempoMonotonicoMs() {
	let sys = Shelly.getComponentStatus("sys") || {};
	return (sys.uptime || 0) * 1000;
}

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
		return {
			unix: unix, h: h, m: m,
			texto: (h < 10 ? "0" : "") + h + ":" + (m < 10 ? "0" : "") + m
		};
	}
	return { unix: 0, h: -1, m: -1, texto: "SIN_RELOJ" };
}

function formatearHora(totalMinutos) {
	let m = ((totalMinutos % 1440) + 1440) % 1440;
	let hh = Math.floor(m / 60);
	let mm = m % 60;
	return (hh < 10 ? "0" : "") + hh + ":" + (mm < 10 ? "0" : "") + mm;
}

function u16BE(v) {
	return String.fromCharCode((v >> 8) & 0xFF, v & 0xFF);
}

function u32BE(v) {
	return String.fromCharCode((v >>> 24) & 0xFF, (v >>> 16) & 0xFF, (v >>> 8) & 0xFF, v & 0xFF);
}

function codificarMedida(valor, factor) {
	if (typeof valor !== "number" || !isFinite(valor) || valor < 0) return 65535;
	let r = Math.round(valor * factor);
	return r > 65534 ? 65534 : r;
}

function construirMensajePush(tipoMensaje, sw) {
	let tiempo = obtenerContextoTemporal();
	let releActivo = (sw && sw.output === true) ? 1 : 0;
	let pot = codificarMedida(sw ? sw.apower : null, 10);
	let ten = codificarMedida(sw ? sw.voltage : null, 10);
	let cor = codificarMedida(sw ? sw.current : null, 1000);

	let flags = 0;
	if (pot !== 65535) flags |= PUSH_FLAG_POWER;
	if (ten !== 65535) flags |= PUSH_FLAG_VOLTAGE;
	if (cor !== 65535) flags |= PUSH_FLAG_CURRENT;
	if (tiempo.unix > 0) flags |= PUSH_FLAG_TIMESTAMP;

	secuenciaPush = (secuenciaPush + 1) & 0xFFFF;

	return "XP" +
		String.fromCharCode(PUSH_VERSION, tipoMensaje) +
		u16BE(sesionPush) +
		u16BE(secuenciaPush) +
		u32BE(tiempo.unix) +
		String.fromCharCode(estadoActual, releActivo, flags) +
		u16BE(pot) + u16BE(ten) + u16BE(cor);
}
// ============================================================================
// 6. DESPACHADOR BLE (PRIORIDAD 1: EVENTOS, 2: SAMPLE AL VUELO, 3: HEARTBEAT)
// ============================================================================
function reiniciarTemporizadorSilencio() {
	if (heartbeatTimer !== null) {
		Timer.clear(heartbeatTimer);
		heartbeatTimer = null;
	}
	heartbeatTimer = Timer.set(HEARTBEAT_MAX_SILENCIO_MS, false, function() {
		heartbeatTimer = null;
		if (colaBLE.length > 0 || heartbeatPendiente) return;

		let swHb = Shelly.getComponentStatus("switch:0");
		if (swHb && swHb.output && typeof swHb.apower === "number" && swHb.apower >= UMBRAL_CARGA_ACTIVA_W) {
			evaluarEstado(swHb.apower, false);
		}
		heartbeatPendiente = true;
		procesarColaBLE();
	});
}

function extraerMuestraAlVuelo() {
	let n = historialEventosW.length;
	if (n === 0) return null;

	let ult = historialEventosW[n - 1];
	if (ult.t <= ultimoSampleEmitidoMs || ult.w < UMBRAL_CARGA_ACTIVA_W) return null;

	let histeresisW = SALTO_MINIMO_CLUSTER_W * (1 + (n / MAX_HISTORIAL_W) * 2);
	if (Math.abs(ult.w - ultimaWPublicadaBLE) < histeresisW) return null;

	let sw = Shelly.getComponentStatus("switch:0");
	if (!sw || !sw.output) return null;

	ultimaWPublicadaBLE = ult.w;
	ultimoSampleEmitidoMs = ult.t;
	return construirMensajePush(PUSH_SAMPLE, sw);
}

function procesarColaBLE() {
	if (advTimer !== null) return;
	if (typeof BLE === "undefined" || typeof BLE.AdvBuilder === "undefined") return;

	let payload = null;
	let msgCritico = null;
	let esHb = false;

	if (colaBLE.length > 0) {
		msgCritico = colaBLE[0];
		payload = msgCritico.payload;
	} else {
		payload = extraerMuestraAlVuelo();
		if (!payload && heartbeatPendiente) {
			heartbeatPendiente = false;
			esHb = true;
			payload = construirMensajePush(PUSH_HEARTBEAT, Shelly.getComponentStatus("switch:0"));
		}
	}
	if (!payload) return;

	BLE.AdvBuilder.reset();
	if (!BLE.AdvBuilder.addShellyManufacturerData(payload)) {
		if (msgCritico) colaBLE.splice(0, 1);
		advTimer = Timer.set(1000, false, function() { advTimer = null; procesarColaBLE(); });
		return;
	}

	if (!BLE.advertiseOnce(BLE.AdvBuilder.build())) {
		if (esHb) heartbeatPendiente = true;
		advTimer = Timer.set(1000, false, function() { advTimer = null; procesarColaBLE(); });
		return;
	}

	ultimoPushMs = obtenerTiempoMonotonicoMs();
	reiniciarTemporizadorSilencio();

	if (msgCritico) {
		if (msgCritico.fase === 0 && msgCritico.repetir && colaBLE.length === 1) {
			msgCritico.fase = 1;
		} else {
			colaBLE.splice(0, 1);
		}
	}

	advTimer = Timer.set(REPETICION_ADV_MS, false, function() {
		advTimer = null;
		procesarColaBLE();
	});
}

function emitirMensajePush(tipoMensaje, sw, repetir) {
	if (typeof BLE === "undefined" || typeof BLE.AdvBuilder === "undefined") return;
	heartbeatPendiente = false;
	if (colaBLE.length >= MAX_COLA_CRITICA_BLE) colaBLE.splice(1, 1);

	colaBLE.push({ payload: construirMensajePush(tipoMensaje, sw), repetir: repetir === true, fase: 0 });
	if (sw && typeof sw.apower === "number") ultimaWPublicadaBLE = sw.apower;
	ultimoSampleEmitidoMs = obtenerTiempoMonotonicoMs();
	procesarColaBLE();
}
// ============================================================================
// 7. REGISTRO KVS, RELÉ Y CORTE NOCTURNO
// ============================================================================
function guardarLogKVS(linea) {
	function escribir(base) {
		let nuevo = base ? (base + "\n" + linea) : linea;
		while (nuevo.length > 240) {
			let salto = nuevo.indexOf("\n");
			nuevo = (salto !== -1) ? nuevo.slice(salto + 1) : nuevo.slice(nuevo.length - 240);
		}
		cacheLogKVS = nuevo;
		Shelly.call("KVS.Set", { key: KVS_KEY_LOG, value: nuevo });
	}
	if (cacheLogKVS !== null) { escribir(cacheLogKVS); return; }
	Shelly.call("KVS.Get", { key: KVS_KEY_LOG }, function(res, err) {
		escribir((err === 0 && res && res.value) ? res.value : "");
	});
}

function cambiarEstadoYRegistrar(nuevoEstado, texto, tipoMensaje) {
	if (typeof nuevoEstado === "number") estadoActual = nuevoEstado;
	let tiempo = obtenerContextoTemporal();
	let linea = "[" + tiempo.texto + "] " + texto;
	print(linea);

	if (vcEstadoEvento) {
		let resumen = nombreEstado(estadoActual) + (subestadoActual ? ":" + subestadoActual : "") + " | " + linea;
		vcEstadoEvento.setValue(resumen.slice(0, 250));
	}

	let tipo = (tipoMensaje === undefined || tipoMensaje === null) ? PUSH_EVENT : tipoMensaje;
	emitirMensajePush(tipo, Shelly.getComponentStatus("switch:0"), true);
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
		evaluarEstado(w, false);
	});
}

function cancelarTemporizadorCorte(motivo) {
	if (pulsoTimer !== null) {
		Timer.clear(pulsoTimer);
		pulsoTimer = null;
		if (motivo) cambiarEstadoYRegistrar(ESTADO_INACTIVO, motivo);
	}
}

function programarPulsoReconexion(nombrePerfil, w) {
	if (pulsoTimer !== null) return;
	let t = obtenerContextoTemporal();
	let esperaMin = 240;
	let infoHora = "sin reloj (4h)";

	if (t.h >= 0) {
		let faltan = (HORA_FIN * 60 + MIN_FIN) - (t.h * 60 + t.m);
		if (faltan <= 30) faltan += 1440;
		esperaMin = Math.min(570, Math.max(1, Math.floor(faltan * 0.75) - 15));
		infoHora = "corte a las " + formatearHora((t.h * 60 + t.m) + esperaMin);
	}

	subestadoActual = "";
	cambiarEstadoYRegistrar(ESTADO_ESPERA_CORTE, "FIN " + nombrePerfil + " (" + w + "W). " + infoHora);

	pulsoTimer = Timer.set(esperaMin * 60000, false, function() {
		pulsoTimer = null;
		corteAutomaticoActivo = true;
		historialEventosW = [];
		cambiarEstadoYRegistrar(ESTADO_CORTE_ACTIVO, "CORTE 15s iniciando...");
		Shelly.call("Switch.Set", { id: 0, on: false, toggle_after: 15 });
	});
}

function procesarEstadoRele(output) {
	if (typeof output !== "boolean") return;
	let ahora = obtenerTiempoMonotonicoMs();

	if (!output) {
		if (corteAutomaticoActivo) return;
		if (estadoActual !== ESTADO_APAGADO) {
			if (estadoActual === ESTADO_DESCONOCIDO) finalizarAprendizajeDispositivo();
			cancelarTemporizadorCorte(null);
			limpiarEvaluacionDiferida();
			historialEventosW = [];
			inicioConsumoSinIdentificarMs = 0;
			subestadoActual = "";
			cambiarEstadoYRegistrar(ESTADO_APAGADO, "Enchufe APAGADO.");
		}
		return;
	}

	if (corteAutomaticoActivo || estadoActual === ESTADO_APAGADO) {
		let eraCorte = corteAutomaticoActivo;
		corteAutomaticoActivo = false;
		subestadoActual = "";
		inicioSesionEncendidoMs = ahora;
		inicioVentanaElasticaMs = ahora;
		inicioConsumoSinIdentificarMs = 0;
		historialEventosW = [{ t: ahora, w: 0 }];
		cambiarEstadoYRegistrar(ESTADO_INACTIVO, eraCorte ? "ENCHUFE REACTIVADO." : "Enchufe ENCENDIDO.");
	}
}
// ============================================================================
// 8. FUENTE ÚNICA E INTEGRACIÓN TEMPORAL
// ============================================================================
function registrarEventoPotencia(ahoraMs, w) {
	let n = historialEventosW.length;
	if (n > 0 && historialEventosW[n - 1].w < UMBRAL_CARGA_ACTIVA_W && w < UMBRAL_CARGA_ACTIVA_W) {
		return;
	}

	if (n >= 3) {
		let prev = historialEventosW[n - 1];
		let ante = historialEventosW[n - 2];
		let cruza = (prev.w >= UMBRAL_CARGA_ACTIVA_W) !== (w >= UMBRAL_CARGA_ACTIVA_W);
		let extremo = ((prev.w - ante.w) * (w - prev.w)) < 0;

		if (!cruza && !extremo) {
			let wMin = w;
			let wMax = w;
			for (let i = 0; i < n; i++) {
				if (historialEventosW[i].w < wMin) wMin = historialEventosW[i].w;
				if (historialEventosW[i].w > wMax) wMax = historialEventosW[i].w;
			}
			let filtro = Math.max(SALTO_MINIMO_CLUSTER_W * 0.25, (wMax - wMin) / MAX_HISTORIAL_W);
			if (Math.abs(w - prev.w) < filtro) {
				prev.t = ahoraMs;
				return;
			}
		}
	}

	historialEventosW.push({ t: ahoraMs, w: w });

	let limite = ahoraMs - VENTANA_GLOBAL_MS;
	while (historialEventosW.length > 2 && historialEventosW[1].t <= limite) {
		historialEventosW.splice(0, 1);
	}

	if (historialEventosW.length > MAX_HISTORIAL_W) {
		let idxMin = 1;
		let minDelta = 999999;
		for (let j = 1; j < historialEventosW.length - 1; j++) {
			let d = Math.abs(historialEventosW[j].w - historialEventosW[j - 1].w) +
				Math.abs(historialEventosW[j + 1].w - historialEventosW[j].w);
			if (d < minDelta) { minDelta = d; idxMin = j; }
		}
		historialEventosW.splice(idxMin, 1);
	}
}

function integrarVentanaTemporal(ahoraMs, ventanaMs) {
	if ((ahoraMs - inicioSesionEncendidoMs) < ventanaMs || historialEventosW.length === 0) return null;

	let inicio = ahoraMs - ventanaMs;
	let energia = 0;
	let pico = 0;
	let min = 99999;

	for (let i = 0; i < historialEventosW.length; i++) {
		let ev = historialEventosW[i];
		let t0 = ev.t < inicio ? inicio : ev.t;
		let t1 = (i + 1 < historialEventosW.length) ? historialEventosW[i + 1].t : ahoraMs;
		if (t1 <= inicio) continue;

		let dt = t1 - t0;
		if (dt > 0) {
			energia += ev.w * dt;
			if (ev.w > pico) pico = ev.w;
			if (ev.w < min) min = ev.w;
		}
	}
	return { media: energia / ventanaMs, pico: pico, min: (min === 99999) ? 0 : min };
}

function evaluarSubestado(p, mediaW) {
	if (!p._subs || p._subs.length === 0) return "";
	if (estadoActual === p._codigo && subestadoActual !== "") {
		for (let i = 0; i < p._subs.length; i++) {
			let s = p._subs[i];
			if (s.nombre === subestadoActual) {
				if (mediaW >= (s.min - p._hist) && mediaW < (s.max + p._hist)) return subestadoActual;
				break;
			}
		}
	}
	for (let i = 0; i < p._subs.length; i++) {
		if (mediaW >= p._subs[i].min && mediaW < p._subs[i].max) return p._subs[i].nombre;
	}
	return "";
}
// ============================================================================
// 9. MÁQUINA DE ESTADOS UNIFICADA (VENTANA ELÁSTICA + GUARDADO EN CALIENTE)
// ============================================================================
function evaluarEstado(w, esDisparoNuevo) {
	let ahora = obtenerTiempoMonotonicoMs();
	if (esDisparoNuevo) registrarEventoPotencia(ahora, w);

	let enReposo = (w < UMBRAL_CARGA_ACTIVA_W);
	let ult = historialEventosW[historialEventosW.length - 1];
	let tiempoEnCeroMs = (enReposo && ult && ult.w < UMBRAL_CARGA_ACTIVA_W) ? (ahora - ult.t) : 0;

	// --- FASE A: REPOSO (< 1W) -> SALIDA DE PERFIL O CONSOLIDACIÓN SI SUPERÓ VENTANA_BASE_MS ---
	if (enReposo) {
		let perfilActivo = obtenerPerfilPorCodigo(estadoActual);
		if (perfilActivo !== null) {
			if (tiempoEnCeroMs >= (perfilActivo._tSal - 150)) {
				subestadoActual = "";
				inicioVentanaElasticaMs = ahora;
				inicioConsumoSinIdentificarMs = 0;
				if (perfilActivo.cicloNocturno) {
					programarPulsoReconexion(perfilActivo.nombre, w);
				} else {
					cambiarEstadoYRegistrar(ESTADO_INACTIVO, perfilActivo.nombre + " apagado (" + (perfilActivo._tSal / 1000) + "s sin consumo).");
				}
			} else {
				programarEvaluacionDiferida(Math.max(200, perfilActivo._tSal - tiempoEnCeroMs));
			}
			return;
		}

		if (estadoActual === ESTADO_DESCONOCIDO) {
			let creado = finalizarAprendizajeDispositivo();
			subestadoActual = "";
			inicioVentanaElasticaMs = ahora;
			inicioConsumoSinIdentificarMs = 0;
			cambiarEstadoYRegistrar(
				ESTADO_INACTIVO,
				creado ? ("Nuevo dispositivo '" + creado.id + "' aprendido y guardado.") : "Carga desconocida finalizada."
			);
			return;
		}

		if (tiempoEnCeroMs >= VENTANA_BASE_MS) {
			inicioConsumoSinIdentificarMs = 0;
			muestrasAprendizaje = [];
		}
		return;
	}

	// --- FASE B: CARGA ACTIVA -> BUSCAR PERFIL COMPATIBLE EN VENTANA ELÁSTICA ---
	if (inicioConsumoSinIdentificarMs === 0) inicioConsumoSinIdentificarMs = ahora;

	let ancla = Math.max(inicioSesionEncendidoMs, inicioVentanaElasticaMs);
	let tDispMs = ahora - ancla;
	let tPendienteMs = null;

	for (let i = 0; i < PERFILES_CARGA.length; i++) {
		let p = PERFILES_CARGA[i];
		if (tDispMs < p._vMin) {
			let falta = p._vMin - tDispMs;
			if (tPendienteMs === null || falta < tPendienteMs) tPendienteMs = falta;
			continue;
		}

		let vEfectiva = Math.min(p._vMax, tDispMs);
		let stats = integrarVentanaTemporal(ahora, vEfectiva);
		if (!stats) continue;

		if (stats.pico < p.picoMinW || stats.media < p.minW || stats.media > p.maxW) continue;
		if (p.tipo === "CONTINUO" && stats.min < (stats.pico * 0.6)) continue;
		if (p.tipo === "PULSANTE" && stats.min > (stats.pico * 0.5)) continue;

		inicioConsumoSinIdentificarMs = 0;
		muestrasAprendizaje = [];
		aprendizajeMinGlobal = 99999;
		aprendizajePicoMax = 0;

		if (estadoActual === ESTADO_ESPERA_CORTE) {
			cancelarTemporizadorCorte(p.cicloNocturno ? ("Carga manual (" + w + "W): corte cancelado.") : null);
		}

		let nuevoSub = evaluarSubestado(p, stats.media);
		if (p.tipo === "PULSANTE" && estadoActual === p._codigo && subestadoActual !== "") {
			let prev = (historialEventosW.length >= 2) ? historialEventosW[historialEventosW.length - 2] : null;
			let flancoSubida = esDisparoNuevo && (w >= p.picoMinW) && (!prev || prev.w < p.picoMinW);
			if (!flancoSubida) nuevoSub = subestadoActual;
		}

		if (estadoActual !== p._codigo || subestadoActual !== nuevoSub) {
			subestadoActual = nuevoSub;
			cambiarEstadoYRegistrar(
				p._codigo,
				p.nombre + (subestadoActual ? " [" + subestadoActual + "]" : "") +
				" activo (media " + stats.media.toFixed(1) + "W, pico " + stats.pico.toFixed(1) +
				"W, ventana " + Math.round(vEfectiva / 1000) + "s)."
			);
		}

		if (p.tipo === "PULSANTE") programarEvaluacionDiferida(p._tSal);
		return;
	}

	// --- FASE C: CARGA ACTIVA SIN PERFIL -> VENTANA ELÁSTICA [VENTANA_BASE_MS .. VENTANA_GLOBAL_MS] ---
	let tSinIdMs = ahora - inicioConsumoSinIdentificarMs;
	let pasoMuestreoMs = Math.max(5000, Math.round((VENTANA_GLOBAL_MS - VENTANA_BASE_MS) / MUESTRAS_APRENDIZAJE_CLUSTER));

	if (tSinIdMs >= (VENTANA_BASE_MS - 150)) {
		let vActual = Math.min(VENTANA_GLOBAL_MS, tSinIdMs);
		let statsDesc = integrarVentanaTemporal(ahora, vActual);
		if (statsDesc && statsDesc.pico >= UMBRAL_CARGA_ACTIVA_W) {
			if (statsDesc.min < aprendizajeMinGlobal) aprendizajeMinGlobal = statsDesc.min;
			if (statsDesc.pico > aprendizajePicoMax) aprendizajePicoMax = statsDesc.pico;

			if (estadoActual !== ESTADO_DESCONOCIDO) {
				subestadoActual = "";
				muestrasAprendizaje = [Math.round(statsDesc.media * 10) / 10];
				cambiarEstadoYRegistrar(
					ESTADO_DESCONOCIDO,
					"DESCONOCIDO detectado (media " + statsDesc.media.toFixed(1) +
					"W, pico " + statsDesc.pico.toFixed(1) + "W). Observando..."
				);
			} else if (muestrasAprendizaje.length < MUESTRAS_APRENDIZAJE_CLUSTER) {
				muestrasAprendizaje.push(Math.round(statsDesc.media * 10) / 10);
			}

			if (tSinIdMs >= (VENTANA_GLOBAL_MS - 150) || muestrasAprendizaje.length >= MUESTRAS_APRENDIZAJE_CLUSTER) {
				let creado = finalizarAprendizajeDispositivo();
				if (creado !== null) {
					inicioConsumoSinIdentificarMs = 0;
					cambiarEstadoYRegistrar(
						creado._codigo,
						creado.nombre + " consolidado en KVS (media " + statsDesc.media.toFixed(1) + "W)."
					);
				}
				return;
			}
		}
		programarEvaluacionDiferida(pasoMuestreoMs);
		return;
	}

	let faltaBase = VENTANA_BASE_MS - tSinIdMs;
	if (tPendienteMs === null || faltaBase < tPendienteMs) tPendienteMs = faltaBase;
	if (tPendienteMs > 0) programarEvaluacionDiferida(tPendienteMs + 200);
}

// ============================================================================
// 10. SUSCRIPCIONES Y ARRANQUE
// ============================================================================
Shelly.addStatusHandler(function(event) {
	if (!dispositivoListo || !event || !event.delta) return;

	if (event.component === VC_SYNC_HORA && typeof event.delta.value === "number" && event.delta.value > 1700000000) {
		let sys = Shelly.getComponentStatus("sys") || {};
		desfaseRelojManual = event.delta.value - (sys.uptime || 0);
		cambiarEstadoYRegistrar(estadoActual, "Reloj sincronizado por App Android.");
	}

	if (event.component === "switch:0" && typeof event.delta.output === "boolean") {
		procesarEstadoRele(event.delta.output);
	}

	if (event.component === "switch:0" && typeof event.delta.apower === "number") {
		let sw = Shelly.getComponentStatus("switch:0");
		if (!sw || !sw.output) return;
		let w = isFinite(event.delta.apower) ? event.delta.apower : 0;
		evaluarEstado(w, true);
		if (w >= UMBRAL_CARGA_ACTIVA_W) procesarColaBLE();
	}
});

Shelly.addEventHandler(function(event) {
	if (!dispositivoListo || !event || !event.info || !event.info.event) return;
	let ev = event.info.event;
	if (ev === "recargar_perfiles") {
		cargarPerfilesDesdeKVS(onPerfilesRecargados);
		return;
	}
	if (ev === "overpower" || ev === "overvoltage" || ev === "overtemp") {
		cambiarEstadoYRegistrar(estadoActual, "ALERTA SEGURIDAD SHELLY: " + ev);
	}
});

Timer.set(1000, false, function() {
	cargarPerfilesDesdeKVS(function() {
		if (dispositivoListo) return;
		dispositivoListo = true;

		let sw = Shelly.getComponentStatus("switch:0");
		if (!sw) return;

		let ahora = obtenerTiempoMonotonicoMs();
		let wInicial = (sw.output && typeof sw.apower === "number" && isFinite(sw.apower)) ? sw.apower : 0;

		inicioSesionEncendidoMs = ahora;
		inicioVentanaElasticaMs = ahora;
		historialEventosW = [{ t: ahora, w: wInicial }];
		estadoActual = sw.output ? ESTADO_INACTIVO : ESTADO_APAGADO;
		ultimoPushMs = ahora;

		reiniciarTemporizadorSilencio();
		cambiarEstadoYRegistrar(
			estadoActual,
			"Script Push v2 iniciado. Relé: " + (sw.output ? "ENCENDIDO" : "APAGADO") + ". Sesión: " + sesionPush,
			PUSH_STARTUP
		);

		if (sw.output && wInicial >= UMBRAL_CARGA_ACTIVA_W) {
			evaluarEstado(wInicial, false);
		}
	});
});
