# Nighthawk Drive: análisis de viabilidad

*Asistente de conducción eficiente y cuidado del motor, integrado en Nighthawk Link.*
Versión 1 · 13-dic-2026 · Estado: **esperando aprobación antes de programar.**

---

## 0. La decisión clave: vive dentro de Nighthawk Link

El prompt original da por hecho que la pantalla del carro solo se alcanza por Android Auto, con sus plantillas cerradas. **En nuestro caso no es así.**

Revisé el código: Nighthawk Link dibuja la pantalla del carro en una **pantalla virtual privada del teléfono** (`CarDisplay` → `VirtualDisplay` → codificador H.264 → CarbitLink → UNI-T). Hoy ahí muestra dos cosas: la pantalla de estado (`CarStatusPresentation`) y Android Auto (`AaCarPresentation`). **Cualquier pantalla nuestra puede ir ahí**, con toque incluido, sin pasar por las reglas de Google.

Por eso:

- **Nighthawk Drive no será una app de Android Auto.** Será un **tercer modo** de Nighthawk Link: `STATUS | AA | DRIVE`, con un botón para cambiar entre Android Auto y el tablero.
- Así se evita la limitación más grande del prompt (sección 7). No hace falta la aprobación de Google ni usar sus plantillas.
- La app también funciona **sola en el teléfono**, sin carro conectado (requisito del prompt).

| Ruta a la pantalla del carro | Tablero propio | Gráficos | Aprobación de Google |
|---|---|---|---|
| Android Auto (Car App Library) | ❌ Solo plantillas | ❌ | Necesaria para publicar |
| **Modo DRIVE en Nighthawk Link** | ✅ Total | ✅ | No aplica (uso propio) |

### YouTube y video (la otra limitación que viste)

Por la misma vía es **técnicamente posible**:

- **Opción A (recomendada):** un `WebView` dentro de nuestra pantalla del carro con YouTube web. Todo queda en nuestra app.
- **Opción B:** duplicar la pantalla del teléfono con `MediaProjection`, lo que sirve para cualquier app. Android pide permiso cada vez y no se ve tan bien.
- **Regla de seguridad, no negociable:** el video **solo con el carro detenido** (GPS a 0 km/h durante unos segundos). Al moverse, se pausa y vuelve al tablero o a Android Auto.
- Es un **proyecto aparte** de Nighthawk Drive. Va en su propia fase.

---

## 1. Arquitectura general

Dos modos de datos con la misma app:

- **Modo Teléfono (ya):** GPS + acelerómetro + giroscopio. Sin hardware extra.
- **Modo OBD (después):** se suma un adaptador ELM327. Mismo código; se activan módulos nuevos.

Módulos (Gradle), siguiendo el prompt pero ajustados a la realidad:

| Módulo | Contenido | Fase |
|---|---|---|
| `drive-core` | Modelos, unidades, perfiles de vehículo, reloj, utilidades | 2 |
| `sensors-phone` | GPS (Fused Location), acelerómetro, giroscopio, fusión y filtrado | 2 |
| `obd-communication` | Bluetooth clásico + BLE, comandos AT del ELM327, sesión de PIDs, reconexión | 5 |
| `telemetry-engine` | Muestreo adaptativo, registro por viaje, eventos, guardado sin pérdida | 3 |
| `driving-analysis` | Fuel Efficiency Score, detección de eventos, recomendaciones | 4 |
| `engine-health` | Engine Care Score, DTC/MIL (solo con OBD) | 5 |
| `trip-history` | Room/SQLite, estadísticas diarias, semanales y mensuales | 3 |
| `maintenance` | Servicios, intervalos, recordatorios por km y fecha | 3 |
| `fuel-log` | Tanqueadas manuales → **consumo real km/L** sin OBD | 3 |
| `car-screen` | Modo DRIVE dentro de Nighthawk Link | 6 |
| `dashboard-ui` | Compose, tema Nighthawk (negro mate + lima) | 2–6 |

Patrón: **MVVM + repositorios**, Kotlin, Coroutines/Flow, Room, Jetpack Compose. Todo **offline**; la nube queda preparada (interfaz de repositorio), pero no se implementa.

**Decisión:** empezar **dentro del repo `nighthawk-aa-bridge`** como módulos nuevos, no como app separada. Así el modo DRIVE accede directo a la pantalla del carro. Si un día se quiere publicar aparte, los módulos se separan.

---

## 2. Diagrama de comunicación

```
                       ┌──────────────────────────── TELÉFONO (S22 / S26) ─────────────────────────────┐
                       │                                                                                │
 GPS / acelerómetro ──►│ sensors-phone ─┐                                                               │
                       │                ├─► telemetry-engine ─► driving-analysis ─► alertas (voz/visual)│
 ELM327 (Bluetooth) ──►│ obd-comm ──────┘         │                    │                                │
   ▲  (Fase 5)         │                          ▼                    ▼                                │
   │                   │                    Room (viajes,       engine-health (solo OBD)                │
 Puerto OBD-II UNI-T   │                    eventos, muestras)                                          │
                       │                          │                                                     │
                       │                          ▼                                                     │
                       │        dashboard-ui (teléfono)   +   modo DRIVE (Presentation en CarDisplay)    │
                       │                                                 │                              │
                       │   Android Auto (servidor local) ─► AA Bridge ───┤ (modo AA)                    │
                       │                                                 ▼                              │
                       │                                VirtualDisplay → H.264 → CarbitLink             │
                       └─────────────────────────────────────────────────┼──────────────────────────────┘
                                                                         │ USB / Wi-Fi Direct
                                                                         ▼
                                                          Pantalla UNI-T (Changan Link, Snapdragon 8155)
                                                          toques ─────────► de vuelta al teléfono
 Audio (alertas, música) ─── Bluetooth del teléfono ───► parlantes del carro
```

---

## 3. Parámetros OBD-II (SAE J1979, modo 01)

**Importante:** cada carro responde solo una parte. La app pregunta primero qué PIDs soporta (`01 00`, `01 20`, `01 40`…) y marca cada dato como **medido / calculado / estimado / no disponible**.

| Dato | PID (modo 01) | Fórmula estándar | ¿Probable en UNI-T 1.5T? |
|---|---|---|---|
| Estado MIL + nº de DTC | `01` | bits | ✅ |
| Estado del sistema de combustible | `03` | enum | ✅ |
| Carga calculada del motor | `04` | A·100/255 % | ✅ |
| Temperatura del refrigerante | `05` | A−40 °C | ✅ |
| Fuel trim corto, banco 1 | `06` | (A−128)·100/128 % | ✅ |
| Fuel trim largo, banco 1 | `07` | (A−128)·100/128 % | ✅ |
| Presión absoluta del múltiple (MAP) | `0B` | A kPa | ✅ (turbo: clave) |
| RPM | `0C` | (256A+B)/4 | ✅ |
| Velocidad | `0D` | A km/h | ✅ |
| Temperatura del aire de admisión | `0F` | A−40 °C | ✅ |
| Flujo de aire (MAF) | `10` | (256A+B)/100 g/s | ⚠️ Puede no estar en motores con MAP |
| Posición del acelerador | `11` | A·100/255 % | ✅ |
| Tiempo desde arranque | `1F` | 256A+B s | ✅ |
| Distancia con MIL encendida | `21` | km | ✅ |
| Voltaje del módulo de control | `42` | (256A+B)/1000 V | ✅ |
| Carga absoluta | `43` | % | ⚠️ |
| Temperatura ambiente | `46` | A−40 °C | ⚠️ |
| Tasa de combustible del motor | `5E` | (256A+B)/20 L/h | ❌ Rara vez en gasolina |

- **Diagnóstico:** modo `03` (DTC guardados), `07` (pendientes) y `01 01` (monitores). **Modo `04` (borrar códigos) excluido: solo lectura**, como pide el prompt.
- **Consumo sin PID 5E:** se estima con MAF, o con MAP+RPM+IAT ("speed-density"), y se marca **"estimado"**. Se calibra contra las tanqueadas reales.
- **Lo que NO da OBD estándar:** temperatura del aceite, de la transmisión y del turbo, y nivel de combustible exacto en muchos carros. Esos datos son **PIDs propios de Changan** (modo 22), no documentados. Quedan fuera de alcance.

---

## 4. Limitaciones del ELM327

- **Lentitud:** un ELM327 por Bluetooth clásico responde unas **5–15 consultas por segundo en total**. Con 8 PIDs, cada uno se actualiza ~1–2 veces por segundo. → Muestreo **por prioridad**: RPM, velocidad y acelerador rápido; temperaturas cada 5–10 s.
- **Clones malos:** los "v1.5" y "v2.1" baratos traen chips falsificados, fallan con comandos AT y se cuelgan. Recomendación: **Vgate iCar Pro (BLE)** u **OBDLink MX+/CX**.
- **Bluetooth:** los adaptadores clásicos usan SPP; los BLE usan GATT y no se emparejan igual. La app debe soportar ambos.
- **Consumo de la batería del carro:** algunos adaptadores se quedan encendidos con el carro apagado. Mejor uno con apagado automático, o desconectarlo.
- **Protocolo:** la UNI-T (gasolina, 2023+) usa casi seguro **ISO 15765-4 CAN 11 bit 500 k**; el ELM lo detecta con `ATSP0`.
- **Solo lectura:** no escribiremos nada en la ECU. Eso también evita problemas con la garantía.

---

## 5. Requisitos de hardware

| Elemento | Modo Teléfono | Modo OBD |
|---|---|---|
| Teléfono Android 10+ con GPS, acelerómetro y giroscopio | ✅ S22 sirve | ✅ |
| Soporte firme para el teléfono (el acelerómetro necesita que no se mueva) | ✅ Muy recomendable | ✅ |
| Cable USB (Nighthawk Link) | Para verlo en la pantalla | Igual |
| Adaptador ELM327 (Vgate iCar Pro u OBDLink) | — | ✅ ~RD$1.500–4.000 |

---

## 6. Requisitos de software

- Android Studio / Gradle 8.9, **JDK 17**, compileSdk 34 (ya instalados en el Mac para Nighthawk Link).
- Kotlin, Compose, Room, Coroutines/Flow, Fused Location Provider (Google Play Services) o `LocationManager` puro, para no depender de Google.
- Permisos: ubicación precisa + **en segundo plano**, servicio en primer plano de tipo `location` (y `connectedDevice` para OBD), Bluetooth (`BLUETOOTH_CONNECT` y `BLUETOOTH_SCAN`), notificaciones y actividad física (opcional, para detectar "estoy manejando").
- Librería OBD candidata: **`kotlin-obd-api` (eltonvs, Apache-2.0)**, o escribir la capa nosotros tomando ideas de **AndrOBD** y **ObdGraphs**. Se decide en la Fase 5, tras revisar su mantenimiento y licencia.

---

## 7. Restricciones actuales de Android Auto (y por qué no nos frenan)

- Google solo permite apps de AA en **categorías fijas**: medios, mensajería, navegación, puntos de interés, IoT, clima y algunas más, siempre con **plantillas**. No permite tableros ni gráficos libres.
- La Car App Library no da acceso a datos del motor del carro. En Android Auto (no Automotive) solo hay unos pocos datos del vehículo, y depende del fabricante.
- AA bloquea video mientras se maneja y en general.
- **Nuestra ruta (modo DRIVE en Nighthawk Link) no usa nada de esto.** El costo: funciona en tu carro con Nighthawk Link, no se publicaría como "app de Android Auto" en la Play Store. Para uso propio es la mejor opción.
- **Seguridad que sí respetamos por nuestra cuenta:** tablero legible de un vistazo, letras grandes, pocas alertas, nada de leer textos largos mientras se maneja, y video solo detenido.

---

## 8. Base de datos (Room)

```
vehicle(id, make, model, year, engine, displacement_cc, fuel_type, aspiration, transmission,
        odometer_start_km, redline_rpm?, normal_coolant_min_c?, normal_coolant_max_c?, notes)

trip(id, vehicle_id, started_at, ended_at, distance_m, duration_s, source{PHONE|OBD|BOTH},
     fuel_score?, engine_score?, overall_score?, idle_s, max_speed_kmh, avg_speed_kmh,
     max_rpm?, avg_rpm?, max_coolant_c?, est_fuel_l?, est_fuel_kind{MEASURED|CALCULATED|ESTIMATED|NONE})

sample(trip_id, t_ms, lat?, lon?, alt_m?, gps_speed_kmh?, accel_long_ms2?, accel_lat_ms2?,
       rpm?, obd_speed_kmh?, coolant_c?, iat_c?, load_pct?, throttle_pct?, map_kpa?, maf_gs?,
       stft_pct?, ltft_pct?, voltage_v?, link_state)         -- columnas null = no disponible

event(id, trip_id, t_start_ms, duration_ms, type{HARSH_ACCEL|HARSH_BRAKE|HIGH_RPM|SUSTAINED_RPM|
      COLD_HIGH_LOAD|HIGH_COOLANT|LONG_IDLE|SPEED_VARIANCE|HARSH_CORNER}, severity{INFO|CAUTION|WARNING|CRITICAL},
      peak_value, context_json)

dtc(id, vehicle_id, trip_id?, code, kind{STORED|PENDING}, first_seen, last_seen, mil_on)

fuel_fill(id, vehicle_id, at, odometer_km, liters, price_total, full_tank)   -- consumo real km/L

maintenance_item(id, vehicle_id, kind, interval_km?, interval_days?, last_done_km, last_done_at, notes)
maintenance_log(id, item_id, done_at, odometer_km, cost?, notes)
```

- Las muestras se guardan **en lotes cada 1–2 s** en una transacción, para no perder datos si la app se cierra.
- Cada viaje guarda de dónde vino cada número (`source`, `est_fuel_kind`), así nunca presentamos un estimado como medido.

---

## 9. Algoritmos de evaluación (propuesta)

### Detección de eventos (modo teléfono)
- **Aceleración longitudinal:** derivada de la velocidad GPS (suavizada) fusionada con el acelerómetro proyectado al eje del carro. Se calibra sola con los primeros minutos de manejo recto, para saber cómo está puesto el teléfono.
- **Umbrales iniciales** (ajustables por perfil, no universales):
  - aceleración brusca > **0,30 g** sostenida 0,5 s
  - frenada brusca < **−0,35 g**
  - curva brusca > **0,35 g lateral**
- **Ralentí largo:** velocidad < 2 km/h durante más de 60 s (con OBD se confirma con RPM > 0).
- **Variación de velocidad:** desviación estándar en ventanas de 30 s, en tramos sin semáforo (velocidad media > 40 km/h).

### Fuel Efficiency Score (0–100)
Empieza en 100 y resta penalizaciones normalizadas por cada 10 km, para no castigar los viajes largos:
- aceleraciones bruscas (−4 c/u, tope −30)
- % de tiempo en ralentí sobre el total (−0,5 por punto %)
- variación de velocidad en crucero (escala 0–15)
- velocidad sostenida > 110 km/h (la resistencia del aire sube con el cuadrado de la velocidad)
- con OBD: % del tiempo con acelerador > 70 % y carga > 80 %

### Engine Care Score (0–100, **solo con OBD**)
- **Motor frío con carga:** refrigerante < 70 °C y (RPM > 3.000 o carga > 60 %). Es la penalización más alta: el aceite frío protege menos.
- tiempo sobre el 85 % de la línea roja del perfil
- refrigerante fuera del rango normal del perfil, aprendido de tus propios viajes si el fabricante no lo da
- voltaje < 13,2 V con el motor encendido → posible alternador o batería, como **"revisar"**, nunca como diagnóstico
- MIL encendida o DTC nuevos → aviso directo

### Puntaje general
- Sin OBD = Fuel Score (se aclara en pantalla).
- Con OBD = 60 % Fuel + 40 % Engine.

### Alertas en tiempo real
- Máximo **1 alerta cada 90 s** salvo "Crítico". Por voz corta y un ícono en el tablero; nada que haya que leer.
- Ejemplos: "Motor frío, suave con el acelerador" · "Frenada fuerte" · "Llevas 3 minutos en ralentí".
- El texto siempre dice **"recomendación"**, nunca "diagnóstico".

---

## 10. Plan por fases (ajustado)

| Fase | Entrega | Necesita OBD |
|---|---|---|
| **1. Investigación y arquitectura** | Este documento ✅ | No |
| **2. Base** | Módulos, Room, perfil de la UNI-T, tablero del teléfono con tema Nighthawk | No |
| **3. Telemetría teléfono** | Servicio de viaje (inicio y fin automáticos), GPS + sensores, eventos, historial, tanqueadas y mantenimiento | No |
| **4. Análisis** | Fuel Efficiency Score, alertas por voz, estadísticas semanales y mensuales con gráficos | No |
| **5. OBD-II** | ELM327 (BT clásico + BLE), detección de PIDs, Engine Care Score, DTC | **Sí** |
| **6. Modo DRIVE en el carro** | Tablero en la pantalla de la UNI-T vía Nighthawk Link, botón AA ⇄ DRIVE | No (mejor con carro) |
| **7. Video detenido** | YouTube por WebView en la pantalla del carro, bloqueado en movimiento | No |
| **8. Pruebas reales** | Calibrar umbrales con tus viajes, validar el consumo contra tanqueadas | Parcial |

**Primera versión útil = Fases 2 a 4**, sin hardware extra. La 5 entra cuando consigas el adaptador; el código queda preparado.

---

## Lo que es posible, lo que requiere hardware y lo que depende de terceros

| | Estado |
|---|---|
| Puntaje de eficiencia, eventos bruscos, historial, mantenimiento, consumo real por tanqueadas | ✅ Posible ya, solo con el teléfono |
| Tablero propio en la pantalla de la UNI-T | ✅ Posible vía Nighthawk Link (falta probar AA Bridge en el carro) |
| YouTube en la pantalla con el carro detenido | ✅ Técnicamente posible (WebView); fase aparte |
| RPM, temperatura, carga, motor frío, DTC, Engine Care Score | 🔌 Requiere adaptador ELM327 |
| Consumo instantáneo medido | 🔌 Requiere OBD con MAF o PID 5E (puede no existir en tu motor) |
| Temperatura de aceite, transmisión y turbo | 🔒 PIDs propios de Changan, no documentados: fuera de alcance |
| Publicarlo como app de Android Auto con tablero | 🚫 Google no lo permite |
| Diagnóstico mecánico certificado | 🚫 Nunca: son recomendaciones |

---

### Bases de código revisadas
- [AndrOBD](https://github.com/fr3ts0n/AndrOBD) (GPL, Java, maduro): referencia para PIDs y DTC.
- [ObdGraphs](https://github.com/simieng/ObdGraphsGiulia) (Kotlin): telemetría y viajes.
- [myOBC](https://github.com/F4de78/myOBC) (MIT, Kotlin) y [ObdLogger](https://github.com/roq3/ObdLogger): uso de `kotlin-obd-api`.
- [Tesis Chalmers: Eco-Score](https://odr.chalmers.se/bitstreams/902cd9b6-9f5d-43de-8a95-f32348962181/download): referencia de puntaje por viaje.
