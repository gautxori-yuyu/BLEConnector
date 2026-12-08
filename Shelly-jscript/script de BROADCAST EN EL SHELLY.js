// ==========================================
// AJUSTES
// ==========================================
let HORA_FIN = 7;          // Hora objetivo de la mañana (07:15)
let MIN_FIN = 15;
let OFFSET_ESPANA = 1;     // +1 invierno (CET), +2 verano (CEST)

let MIN_W = 3.0;           // Por debajo de 3.0W = dejó de cargar
let MAX_W = 15.0;          // Rango máximo del cargador Xiaomi

// ==========================================
// COMPONENTES VIRTUALES Y ESTADO
// ==========================================
let vcEvento = Virtual.getHandle("text:200");
let vcEstado = Virtual.getHandle("text:201");
let vcContador = Virtual.getHandle("number:200");
let vcSyncHora = Virtual.getHandle("number:201");

let pulsoTimer = null;
let eraXiaomi = false;
let desfaseRelojManual = 0; // Segundos calculados si Android nos pasa la hora

// Escucha cambios en number:201 para sincronizar la hora desde Android sin importar el ID del script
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
  // 1. Si el Shelly tiene hora NTP válida
  if (sys.time && sys.time.indexOf(":") !== -1) {
    let p = sys.time.split(":");
    return { h: parseInt(p[0], 10), m: parseInt(p[1], 10), texto: sys.time };
  }
  // 2. Si no tiene internet, usamos la hora inyectada por Android + uptime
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

// Emite un anuncio BLE personalizado con el ID de evento para despertar al móvil
function emitirBroadcastBLE(idEvento, codigoEstado) {
  // Cabecera Manufacturer Data: ID Shelly (0x0BA9) + Firma 'XM' (0x58, 0x4D) + idEvento (2 bytes) + estado (1 byte)
  let b1 = (idEvento >> 8) & 0xFF;
  let b2 = idEvento & 0xFF;
  let payload = [
    0x02, 0x01, 0x06, // Flags BLE estándar
    0x07, 0xFF, 0xA9, 0x0B, 0x58, 0x4D, b1, b2, codigoEstado
  ];
  
  // Nota: Requiere tener BLE activo en la configuración del Shelly
  BLE.GAP.advData({ adv_data: payload });
  BLE.GAP.advEnable({ enable: true });
}

function registrar(texto, codigoEstado) {
  let reloj = obtenerHoraActual();
  let etiquetaHora = reloj ? reloj.texto : "SIN_RELOJ";
  let linea = "[" + etiquetaHora + "] " + texto;
  print(linea);

  // 1. Actualizar Componentes Virtuales
  let nuevoId = (vcContador.getValue() || 0) + 1;
  if (nuevoId > 65000) nuevoId = 1;
  
  vcContador.setValue(nuevoId);
  vcEvento.setValue(linea.slice(0, 250));
  if (codigoEstado !== undefined) {
    let nombresEstado = ["INACTIVO", "CARGANDO", "ESPERA_CORTE", "CORTE_ACTIVO"];
    vcEstado.setValue(nombresEstado[codigoEstado] || "INFO");
  }

  // 2. Lanzar Broadcast BLE para que Android lo detecte sin polling
  emitirBroadcastBLE(nuevoId, codigoEstado || 0);

  // 3. Guardar respaldo en KVS por si el móvil estaba fuera de cobertura BLE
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

  registrar("FIN (" + watiosActuales + "W). " + infoHora, 2);

  pulsoTimer = Timer.set(esperaMin * 60000, false, function() {
    registrar("CORTE 15s iniciando...", 3);
    pulsoTimer = null;
    eraXiaomi = false;
    Shelly.call("Switch.Set", { id: 0, on: false });

    Timer.set(15000, false, function() {
      Shelly.call("Switch.Set", { id: 0, on: true });
      registrar("ENCHUFE REACTIVADO.", 0);
    });
  });
}

Timer.set(15000, true, function() {
  let sw = Shelly.getComponentStatus("switch:0");
  if (!sw || !sw.output) return;
  let w = sw.apower || 0;

  if (w >= MIN_W && w <= MAX_W) {
    if (pulsoTimer !== null) {
      Timer.clear(pulsoTimer);
      pulsoTimer = null;
      registrar("Carga manual (" + w + "W): corte cancelado.", 1);
    }
    if (!eraXiaomi) {
      registrar("CARGANDO (" + w + "W). Vigilando.", 1);
    }
    eraXiaomi = true;
  } else if (w > MAX_W) {
    eraXiaomi = false;
    if (pulsoTimer !== null) {
      Timer.clear(pulsoTimer);
      pulsoTimer = null;
      registrar("Consumo > " + MAX_W + "W (" + w + "W): pausado.", 0);
    }
  } else if (w < MIN_W && eraXiaomi) {
    eraXiaomi = false;
    programarPulsoReconexion(w);
  }
});

Timer.set(1000, false, function() {
  emitirBroadcastBLE(0, 0);
  registrar("Script iniciado (" + MIN_W + "-" + MAX_W + "W).", 0);
});
