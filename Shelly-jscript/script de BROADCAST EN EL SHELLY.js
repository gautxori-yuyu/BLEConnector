// ==========================================
// AJUSTES DE HORARIO Y ZONA
// ==========================================
let HORA_FIN = 7;          // Hora objetivo de la mañana (07:15)
let MIN_FIN = 15;
let OFFSET_ESPANA = 1;     // +1 invierno (CET), +2 verano (CEST)

// ==========================================
// PERFILES DE CONSUMO (WATIOS)
// ==========================================
let XIAOMI_MIN_W = 3.0;    // Por debajo de 3.0W = dejó de cargar
let XIAOMI_MAX_W = 18.0;   // Margen superior seguro para cargador Xiaomi
let PULSOS_UMBRAL_W = 25.0;// Cualquier pico > 25W identifica manta/aparato de pulsos

// Ventana de memoria (muestras cada 10s -> 30 muestras = 5 minutos)
let INTERVALO_MS = 10000;
let VENTANA_MUESTRAS = 30; 

// ==========================================
// COMPONENTES VIRTUALES Y ESTADO
// ==========================================
let vcEvento = Virtual.getHandle("text:200");
let vcEstado = Virtual.getHandle("text:201");
let vcContador = Virtual.getHandle("number:200");
let vcSyncHora = Virtual.getHandle("number:201");

let pulsoTimer = null;
let desfaseRelojManual = 0;

// Modos: "LIBRE", "XIAOMI", "PULSOS", "ESPERA_CORTE", "APAGADO"
let historialW = [];
let modoActual = "LIBRE";

Shelly.addStatusHandler(function(event) {
  if (event && event.component === "number:201" && event.delta && typeof event.delta.value === "number") {
    let unixApp = event.delta.value;
    if (unixApp > 1700000000) {
      let sys = Shelly.getComponentStatus("sys") || {};
      desfaseRelojManual = unixApp - (sys.uptime || 0);
      registrar("Reloj sincronizado por App Android.");
    }
  }
});

function obtenerHoraActual() {
  let sys = Shelly.getComponentStatus("sys") || {};
  if (sys.time && sys.time.indexOf(":") !== -1) {
    let p = sys.time.split(":");
    return { h: parseInt(p[0], 10), m: parseInt(p[1], 10), texto: sys.time };
  }
  if (desfaseRelojManual > 0) {
    let unixEstimado = desfaseRelojManual + (sys.uptime || 0);
    let segDia = (unixEstimado + (OFFSET_ESPANA * 3600)) % 86400;
    let h = Math.floor(segDia / 3600);
    let m = Math.floor((segDia % 3600) / 60);
    let txt = (h < 10 ? "0" : "") + h + ":" + (m < 10 ? "0" : "") + m;
    return { h: h, m: m, texto: txt };
  }
  return null;
}

function formatearHora(totalMinutos) {
  let m = ((totalMinutos % 1440) + 1440) % 1440;
  let hh = Math.floor(m / 60);
  let mm = m % 60;
  return (hh < 10 ? "0" : "") + hh + ":" + (mm < 10 ? "0" : "") + mm;
}

// Códigos de estado:
// 0=INACTIVO, 1=CARGANDO_XIAOMI, 2=ESPERA_CORTE, 3=CORTE_ACTIVO, 4=DISPOSITIVO_PULSOS, 5=ENCHUFE_APAGADO
// El telefono escanea en LOW_POWER (ventana corta, cada varios segundos).
// Un solo advertiseOnce puede caer fuera de esa ventana y el aviso se pierde.
// Se repite el MISMO id de evento durante unos segundos: el movil deduplica por id
// y el Shelly no se queda anunciando de continuo. Solo gasta radio al cambiar el estado.
function emitirBroadcastBLE(idEvento, codigoEstado) {
  if (typeof BLE === "undefined" || typeof BLE.AdvBuilder === "undefined") {
    return;
  }
  let b1 = (idEvento >> 8) & 0xFF;
  let b2 = idEvento & 0xFF;
  let est = (codigoEstado || 0) & 0xFF;

  let customData = String.fromCharCode(0x58, 0x4D, b1, b2, est);

  function disparar() {
    BLE.AdvBuilder.reset();
    if (BLE.AdvBuilder.addShellyManufacturerData(customData)) {
      BLE.advertiseOnce(BLE.AdvBuilder.build());
    }
  }
  disparar();
  Timer.set(1200, false, disparar);
  Timer.set(2400, false, disparar);
  Timer.set(3600, false, disparar);
  Timer.set(4800, false, disparar);
}

function codigoDesdeModo() {
  // El telefono pinta el codigo del anuncio. Un aviso sin codigo (reloj, texto)
  // no debe forzar 0: eso sustituia "manta activa" por "enchufe en espera".
  if (modoActual === "XIAOMI") return 1;
  if (modoActual === "ESPERA_CORTE") return 2;
  if (modoActual === "PULSOS") return 4;
  if (modoActual === "APAGADO") return 5;
  return 0;
}

function registrar(texto, codigoEstado) {
  let reloj = obtenerHoraActual();
  let etiquetaHora = reloj ? reloj.texto : "SIN_RELOJ";
  let linea = "[" + etiquetaHora + "] " + texto;
  print(linea);

  let nuevoId = (vcContador.getValue() || 0) + 1;
  if (nuevoId > 65000) nuevoId = 1;
  
  vcContador.setValue(nuevoId);
  vcEvento.setValue(linea.slice(0, 250));
  let codigo = (codigoEstado === undefined || codigoEstado === null) ? codigoDesdeModo() : codigoEstado;
  if (codigoEstado !== undefined && codigoEstado !== null) {
    let nombresEstado = ["INACTIVO", "CARGANDO", "ESPERA_CORTE", "CORTE_ACTIVO", "MANTA_PULSOS", "APAGADO"];
    vcEstado.setValue(nombresEstado[codigoEstado] || "INFO");
  }

  emitirBroadcastBLE(nuevoId, codigo);

  Shelly.call("KVS.Get", { key: "log_xiaomi" }, function(res, err_code) {
    let actual = (err_code === 0 && res && res.value) ? res.value : "";
    let nuevo = actual ? (actual + "\n" + linea) : linea;
    while (nuevo.length > 240) {
      let salto = nuevo.indexOf("\n");
      nuevo = (salto !== -1) ? nuevo.slice(salto + 1) : nuevo.slice(nuevo.length - 240);
    }
    Shelly.call("KVS.Set", { key: "log_xiaomi", value: nuevo });
  });
}

function cancelarTemporizadorCorte(motivo) {
  if (pulsoTimer !== null) {
    Timer.clear(pulsoTimer);
    pulsoTimer = null;
    if (motivo) registrar(motivo, 0);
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
    if (faltan <= 30) faltan += 1440;

    esperaMin = Math.min(570, Math.max(1, Math.floor(faltan * 0.75) - 15));
    let horaReinicio = formatearHora(ahoraMin + esperaMin);
    infoHora = "corte a las " + horaReinicio + " (" + esperaMin + "m)";
  }

  modoActual = "ESPERA_CORTE";
  registrar("FIN XIAOMI (" + watiosActuales + "W). " + infoHora, 2);

  pulsoTimer = Timer.set(esperaMin * 60000, false, function() {
    registrar("CORTE 15s iniciando...", 3);
    pulsoTimer = null;
    modoActual = "LIBRE";
    historialW = [];
    Shelly.call("Switch.Set", { id: 0, on: false });

    Timer.set(15000, false, function() {
      Shelly.call("Switch.Set", { id: 0, on: true });
      registrar("ENCHUFE REACTIVADO.", 0);
    });
  });
}

// ==========================================
// BUCLE PRINCIPAL DE ANÁLISIS (CADA 10s)
// ==========================================
Timer.set(INTERVALO_MS, true, function() {
  let sw = Shelly.getComponentStatus("switch:0");
  if (!sw) return;

  // 0. Detectar si el enchufe está apagado manualmente (fuera del corte automático de 15s)
  if (!sw.output) {
    if (modoActual !== "APAGADO") {
      cancelarTemporizadorCorte(null);
      historialW = [];
      modoActual = "APAGADO";
      registrar("Enchufe APAGADO.", 5);
    }
    return;
  } else if (modoActual === "APAGADO") {
    modoActual = "LIBRE";
    registrar("Enchufe ENCENDIDO.", 0);
  }

  let w = sw.apower || 0;

  // 1. Actualizar ventana deslizante (últimos 5 minutos)
  historialW.push(w);
  if (historialW.length > VENTANA_MUESTRAS) {
    historialW.splice(0, 1);
  }

  let picoVentana = 0;
  for (let i = 0; i < historialW.length; i++) {
    if (historialW[i] > picoVentana) picoVentana = historialW[i];
  }

  // 2. PRIORIDAD 1: Dispositivo de pulsos (manta eléctrica)
  if (picoVentana >= PULSOS_UMBRAL_W) {
    cancelarTemporizadorCorte(null);
    if (modoActual !== "PULSOS") {
      modoActual = "PULSOS";
      registrar("Manta/Dispositivo pulsos activo (pico " + picoVentana + "W).", 4);
    }
    return;
  }

  // 3. Fin de dispositivo de pulsos tras 5 minutos sin picos > 25W
  if (modoActual === "PULSOS") {
    modoActual = "LIBRE";
    registrar("Manta/Dispositivo pulsos apagado o desconectado.", 0);
    return;
  }

  // 4. PRIORIDAD 2: Detección de cargador Xiaomi
  let ultimas3EnRango = false;
  if (historialW.length >= 3) {
    let n = historialW.length;
    ultimas3EnRango = (
      historialW[n - 1] >= XIAOMI_MIN_W && historialW[n - 1] <= XIAOMI_MAX_W &&
      historialW[n - 2] >= XIAOMI_MIN_W && historialW[n - 2] <= XIAOMI_MAX_W &&
      historialW[n - 3] >= XIAOMI_MIN_W && historialW[n - 3] <= XIAOMI_MAX_W
    );
  }

  if (ultimas3EnRango) {
    if (modoActual === "ESPERA_CORTE") {
      cancelarTemporizadorCorte("Carga manual (" + w + "W): corte cancelado.");
    }
    if (modoActual !== "XIAOMI") {
      modoActual = "XIAOMI";
      registrar("CARGANDO XIAOMI (" + w + "W). Vigilando.", 1);
    }
  } else if (modoActual === "XIAOMI" && w < XIAOMI_MIN_W) {
    programarPulsoReconexion(w);
  }
});

Timer.set(1000, false, function() {
  registrar("Script v2.1 iniciado.", 0);
});