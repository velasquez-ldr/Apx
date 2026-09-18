<p align="center">
  <img src="art/apx-icon.svg" width="128" alt="Icono de Apx">
</p>

<h1 align="center">Apx</h1>
<p align="center"><b>Tus apps, cada una en su burbuja.</b><br>
Instala aplicaciones aisladas del resto del sistema, como si fueran contenedores.</p>

---

## ¿Qué es Apx?

Apx crea un **contenedor** en tu teléfono Android: un espacio separado donde las apps que
instales tienen sus propios datos, archivos y cuentas, y **no pueden ver tus apps ni tu
información personal**. Es como un espacio de trabajo, pero pensado para aislar aplicaciones.

- Sin root.
- Sin apps adicionales (ni Shizuku).
- Todo ocurre dentro del teléfono: nada sale a internet.

## Funciones

### Contenedor
- **Crear el contenedor** con el asistente de Android, en un toque.
- **Aislar** cualquier app que ya tengas instalada: se crea una copia independiente, sin datos compartidos con la original.
- **Instalar APK** directamente en el contenedor, desde tu almacenamiento personal (Descargas, Fotos…). Varios archivos se instalan como una sola app (base + *splits*).
- **Play Store dentro del contenedor**, para descargar apps que nunca tocan tu perfil personal.
- **Abrir** las apps aisladas desde Apx o desde el launcher (llevan el icono de maletín 💼).
- **Quitar** una app del contenedor (mantener pulsada en «Aisladas»); la de tu perfil personal no se toca.
- **Pausar / reanudar** el contenedor: todas sus apps se detienen y dejan de enviar notificaciones.
- **Congelar / descongelar** apps: no se ejecutan ni aparecen, pero conservan sus datos.
- **Eliminar el contenedor** completo.

### Privacidad (Gestionar → Privacidad)
Reglas que Apx aplica como administrador del contenedor; las apps aisladas no pueden saltárselas.

| Regla | Qué hace |
|---|---|
| **Bloqueo propio** | PIN, patrón o huella solo para el contenedor, distinto del del teléfono. Botón «Bloquear ya». |
| **Permisos por app** | Bloquear cámara, micrófono, ubicación, contactos, archivos, teléfono, SMS, calendario, dispositivos cercanos y sensores. Quedan denegados y la app no puede volver a pedirlos. |
| **Ocultar contactos** | Tu perfil personal no ve los contactos del contenedor (ni en búsquedas ni en llamadas). |
| **Bloquear copiar y pegar** | Lo copiado en una app aislada no se puede pegar en tu perfil personal. |
| **Bloquear compartir** | Tus apps personales no pueden enviar archivos ni enlaces al contenedor. |
| **Bloquear capturas** | Sin capturas ni grabación de pantalla en las apps aisladas. |

### Modo rápido ⚡
Apx se conecta al **adb de su propio teléfono** (depuración inalámbrica) para instalar apps
directamente con el gestor de paquetes de Android, **al instante y sin pantallas de
confirmación**. Es lo mismo que hace Shizuku, pero integrado en Apx.

- Se empareja **una sola vez**, con el código de 6 dígitos de los ajustes, que se escribe en una notificación de Apx sin salir de los ajustes.
- La depuración inalámbrica **solo hace falta al instalar o quitar apps**. Las apps aisladas funcionan siempre, con o sin ella.
- Tras reiniciar o cambiar de wifi, Android apaga la depuración inalámbrica: basta con volver a activarla (no hay que emparejar de nuevo).

## Cómo usarlo

1. Abre Apx y pulsa **Crear contenedor**. Sigue el asistente de Android.
2. Activa el **modo rápido**: toca «Modo rápido desactivado» → **Emparejar** →
   activa *Depuración inalámbrica* → *Vincular dispositivo con un código de vinculación* →
   escribe el código en la notificación de Apx.
3. En la pestaña **Instalar**, pulsa **Aislar** en la app que quieras.
4. Tus apps aisladas aparecen en **Aisladas** y en el launcher con el maletín.
5. Ajusta la privacidad en **Gestionar → Privacidad**, y los permisos de cada app en **Gestionar → (app) → Permisos**.

## Cómo funciona

### El contenedor es un perfil de trabajo
Android no permite a una app normal crear contenedores reales. Apx usa el mecanismo oficial:
un **perfil de trabajo** (*managed profile*) del que Apx es el **propietario** (*profile owner*).
Android lo trata como un usuario aparte (en el teléfono de pruebas, el usuario `10`).

Apx se ejecuta en los dos lados:

```
 Perfil personal (usuario 0)               Contenedor (usuario 10)
 ┌───────────────────────────┐             ┌───────────────────────────┐
 │ MainActivity              │  «compartir» │ CommandActivity           │
 │  lista, aislar, pausar    │ ───────────▶ │  instala con PackageInstaller
 │                           │              │ ManagerActivity           │
 │ LocalAdb (modo rápido) ───┼── adb ──────▶│  congelar, Play Store     │
 │  pm install-existing      │              │ PrivacyActivity           │
 │  --user 10 <paquete>      │              │  reglas y permisos        │
 └───────────────────────────┘              └───────────────────────────┘
```

### Tres formas de instalar en el contenedor
| Vía | Cómo | Cuándo funciona |
|---|---|---|
| **Modo rápido** | `pm install-existing --user 10` / `pm install-create…` por adb local | Siempre (recomendado) |
| **Método normal** | La orden viaja por el canal «compartir» (`ACTION_SEND` con tipo `application/vnd.apx.install`); el contenedor copia el APK de `/data/app` y lo instala con `PackageInstaller` | Siempre, con el permiso «Instalar apps desconocidas» concedido en el contenedor. Pide confirmación al instalador del sistema |
| **Play Store del contenedor** | Se activa con `enableSystemApp` | Siempre |

## Lo que descubrimos en Xiaomi (HyperOS / MIUI)

El teléfono de pruebas (POCO F3, Android 16) sacó a la luz varios bloqueos. Estos son los que se resolvieron:

| Problema | Causa | Solución |
|---|---|---|
| La orden «Aislar» no llegaba al contenedor | HyperOS ignora los filtros entre perfiles que añade la app (`cannot be forwarded from user 0 to user 10`) | Enviar la orden por `ACTION_SEND`, que Android siempre reenvía al perfil de trabajo, dirigida al reenviador del sistema |
| «Apps conectadas» (`CrossProfileApps`) no disponible | Android no deja usarlo al propietario del perfil | Descartado |
| `installExistingPackage` falla | Solo está permitido a administradores «afiliados» (empresas) | Copiar el APK de `/data/app` e instalarlo con `PackageInstaller` |
| El aviso de «instalación lista» no llegaba | Android 15+ bloquea que el sistema abra actividades de la app (`Abort background activity starts`) | Recibir el resultado por `BroadcastReceiver` |
| *«Tu administrador no permite instalar apps de fuentes desconocidas»* | Restricciones por defecto del perfil de trabajo | Apx quita `no_install_unknown_sources`, `no_install_apps` y `no_debugging_features` |
| El mismo aviso, aun sin restricciones | No era Xiaomi: Android exige el permiso por app **«Instalar apps desconocidas»** (`REQUEST_INSTALL_PACKAGES`) y el propietario del perfil **no puede concedérselo a sí mismo**. El mensaje habla del administrador, así que parecía una política del contenedor | Concederlo por adb (`appops set --user 10 … allow`) al activar el modo rápido; si no hay adb, `CommandActivity` lleva al usuario a darlo a mano |
| `pm install-commit` se queda colgado con APK grandes | **Play Protect** verifica toda instalación por adb y no contesta; medido: 35 MB → +5 min colgado frente a 2 s sin verificar. HyperOS no admite `--skip-verification` | Desactivar `verifier_verify_adb_installs` solo durante la instalación y restaurarlo siempre |
| El selector de APK dice «No se pueden seleccionar archivos trabajo» | El selector del sistema recuerda la pestaña de perfil y se queda en «Trabajo», donde una app personal no puede leer | Aceptar el APK directamente desde el gestor de archivos (`ACTION_VIEW`/`ACTION_SEND`), sin pasar por el selector |

## Estructura del código

```
app/src/main/java/com/example/apx/
├── Container.kt              Configuración del contenedor (perfil de trabajo) e intents de instalación
├── ApxAdminReceiver.kt       Recibe el fin del aprovisionamiento
├── ProvisioningActivities.kt Pasos del asistente de Android (modo y cumplimiento de políticas)
├── MainActivity.kt           Pantalla principal (perfil personal): aislar, instalar APK, pausar, modo rápido
├── ManagerActivity.kt        Gestor dentro del contenedor: congelar, Play Store, permisos, desinstalar
├── PrivacyActivity.kt        Pantalla de privacidad del contenedor
├── Privacy.kt                Reglas de privacidad y permisos por app
├── CommandActivity.kt        Recibe órdenes en el contenedor e instala con PackageInstaller
├── ApkInstaller.kt           Sesiones de PackageInstaller + receptor del resultado
├── LocalAdb.kt               Modo rápido: conexión adb local, identidad (clave + certificado) y comandos pm
├── PairingService.kt         Emparejamiento: notificación con el código + búsqueda mDNS del puerto
├── AppAdapter.kt             Listas de apps (cuadrícula, instalar, gestionar)
└── Insets.kt                 Utilidades de interfaz (barras del sistema, estados vacíos)

art/apx-icon.svg              Icono original en SVG
```

## Compilar

Requisitos: Android Studio reciente (AGP 9.3), JDK 17+, Android SDK 37.

```bash
./gradlew assembleDebug     # app/build/outputs/apk/debug/app-debug.apk   (~32 MB, todas las ABI)
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk (~21 MB, solo arm64-v8a)
adb install -r app/build/outputs/apk/release/app-release.apk
```

- **minSdk 28** (Android 9), **targetSdk 37**.
- La interfaz usa Views + Material 3, con tema propio claro y oscuro.

### Dependencias

| Librería | Uso |
|---|---|
| AndroidX AppCompat, Core KTX, Material 1.14 | Interfaz |
| [libadb-android](https://github.com/MuntashirAkon/libadb-android) 3.1.1 (JitPack) | Protocolo adb y emparejamiento por código |
| Conscrypt 2.5.3 | TLS 1.3 para el emparejamiento |
| Bouncy Castle PKIX 1.81 | Certificado propio de Apx ante adb |

## Limitaciones

- **Un solo contenedor.** Android permite un único perfil de trabajo por teléfono. Las apps del contenedor están separadas de tu perfil personal, pero no entre sí: comparten el almacenamiento, las cuentas y los contactos del contenedor.
- Si ya hay otro perfil de trabajo (Shelter, Island o uno de empresa), Apx no puede crear el suyo.
- Android no deja a Apx *conceder* cámara, micrófono ni ubicación a las apps aisladas; solo bloquearlos.
- El modo rápido no es imprescindible para instalar APKs en el contenedor: el gestor de dentro también puede, con el permiso «Instalar apps desconocidas» concedido. Sí lo es para **aislar** apps ya instaladas al instante.

## Firma y publicación

⚠️ **El contenedor está ligado a la firma de Apx.** Si la firma o el nombre del paquete cambian,
Android no deja actualizar la app sin borrar antes el contenedor.

Por eso, de momento, el *release* se firma con la misma clave que el *debug*. Antes de publicar en Play Store hay que:
1. Cambiar el paquete `com.example.apx` por uno propio.
2. Crear una clave de firma de release.
3. Recrear el contenedor una vez, porque los dos cambios lo invalidan.

## Ideas pendientes

- **Grupos** dentro del contenedor («Trabajo», «Redes», «Juegos») con congelado automático.
- **Pausa programada** del contenedor (por horario o al bloquear la pantalla).
- **Botón en ajustes rápidos** para pausar o reanudar.
- **Contenedores extra** mediante usuarios secundarios, con el modo rápido.
- Que la tarjeta «Instalar APK» del gestor use también el modo rápido (evitaría la confirmación del instalador del sistema).
- Limpiar el canal de filtros entre perfiles que HyperOS ignora.
- Control de versiones con git.
