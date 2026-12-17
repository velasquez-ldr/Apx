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

<p align="center">
  <img src="docs/capturas/inicio.png" width="240" alt="Pantalla principal de Apx con el contenedor activo">
  <img src="docs/capturas/tutorial.png" width="240" alt="Tutorial guiado: círculo de luz sobre la pantalla de bienvenida">
  <img src="docs/capturas/modo-rapido.png" width="240" alt="Tutorial guiado: explicación del modo rápido">
</p>

## Requisitos

| | Versión mínima |
|---|---|
| **Apx** (contenedor, aislar apps, privacidad) | Android 9 |
| **Modo rápido** (depuración inalámbrica) | Android 11 |
| **Encendido automático** del modo rápido | Android 11 + wifi |

- El teléfono debe permitir **perfiles de trabajo** (casi todos lo hacen) y no tener ya otro (Shelter, Island o uno de empresa).
- **Xiaomi (HyperOS / MIUI):** para el encendido automático hay que activar una vez *Opciones de desarrollador → Depuración USB (ajustes de seguridad)*. Apx lo explica cuando hace falta, y después se puede volver a desactivar.

## Descargar e instalar

1. Descarga el APK de la última versión en **[Releases](https://github.com/velasquez-ldr/Apx/releases)**.
2. Ábrelo en el teléfono y permite instalar apps de esa fuente si Android lo pide.
3. Abre Apx: un tutorial guiado explica cada parte. Se puede repetir con el botón **(?)**.

> Las versiones publicadas en *Releases* son las únicas oficiales. No instales Apx desde otros sitios: una copia modificada tendría el mismo control sobre tu teléfono que Apx (ver [Aviso de seguridad](#aviso-de-seguridad)).

## Funciones

### Contenedor
- **Crear el contenedor** con el asistente de Android, en un toque.
- **Aislar** cualquier app que ya tengas instalada: se crea una copia independiente, sin datos compartidos con la original.
- **Instalar APK** directamente en el contenedor, desde tu almacenamiento personal (Descargas, Fotos…). Varios archivos se instalan como una sola app (base + *splits*).
- **Instalar desde el gestor de archivos**: toca un APK y elige *Abrir con → Apx* o *Compartir → Apx*. Antes de instalar, Apx enseña el nombre, el icono, el paquete y la versión **leídos del propio APK** (no del nombre del archivo, que se puede falsificar) y pide confirmación.
- **Navegador incluido**: al crear el contenedor, Apx añade tu navegador predeterminado (o Chrome, o Brave) para que las apps aisladas puedan abrir enlaces. Es una copia independiente, sin tu historial, contraseñas ni sesiones. Con el modo rápido se añade solo; sin él, Apx pregunta.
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
| **Permisos por app** | Para cada grupo (notificaciones, cámara, micrófono, ubicación, contactos, archivos, teléfono, SMS, calendario, dispositivos cercanos y sensores): **Preguntar**, **Permitido** o **Bloqueado**, y «Bloquear todo». Bloqueado = denegado sin poder volver a pedirlo. Android no deja a Apx *conceder* cámara, micrófono, ubicación ni sensores. |
| **Ocultar notificaciones** | Las apps personales que leen notificaciones (relojes, automatizadores) no ven las del contenedor. |
| **Cuarentena** | Cada app nueva del contenedor empieza con todos sus permisos sensibles bloqueados (menos notificaciones); se desbloquea solo lo necesario. Se aplica al abrir el gestor. |
| **Solo accesibilidad del sistema** | Ninguna app del contenedor puede ser servicio de accesibilidad (leer y tocar la pantalla). |
| **Bloquear ventanas encima** | Sin superposiciones: el truco de las pantallas falsas de inicio de sesión. |
| **Solo teclados del sistema** | Una app no puede meter un teclado que lea lo que escribes. |
| **Bloquear VPN** | Ninguna app del contenedor puede crear una VPN para desviar el tráfico. |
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
- **Encendido automático**: tras el primer emparejamiento, Apx se concede (por adb) el permiso de ajustes seguros y desde entonces **enciende sola la depuración inalámbrica** cuando la necesita y la **apaga** un minuto después de dejar de usar Apx. No hay que volver a Ajustes al reiniciar o cambiar de wifi. Requisitos: estar en una wifi (Android no la enciende con datos móviles) y, la primera vez en cada red, elegir «Permitir siempre en esta red» si Android pregunta.
- **Revisión de Play Protect: la decides tú.** Play Protect revisa cada APK instalado por adb y, con archivos grandes, puede tardar minutos o quedarse colgado (medido: 35 MB → más de 5 minutos, frente a 2 segundos sin revisión). La primera vez, Apx pregunta si quieres saltarte esa revisión. Si dices que sí, la apaga solo durante la instalación y la restaura siempre, incluso si la app se cierra a medias. Se cambia tocando «Modo rápido activo». Para APKs de origen desconocido conviene **mantenerla**.
- Con el modo rápido, Apx se concede sola, dentro del contenedor, el permiso «Instalar apps desconocidas» que necesita el gestor de dentro.

### Seguridad
Protecciones que Apx aplica sin que tengas que hacer nada.

| Protección | Qué hace |
|---|---|
| **Sin «hermanos»** | Ninguna app del contenedor puede instalar otras apps, ni aunque le des el permiso «Instalar apps desconocidas» (Android lo muestra bloqueado por el administrador). Es el truco típico de una app maliciosa: parecer inofensiva y colar después a otras. Apx abre el bloqueo solo mientras instala algo que tú pediste, y lo cierra al terminar. |
| **Vigilancia de «hermanos»** | Red de seguridad por si algo se cuela. Al abrir el gestor del contenedor, Apx congela cualquier app que haya instalado otra app normal del contenedor y te avisa de quién fue. «Aprobar» la descongela; descongelarla tú a mano también cuenta como aprobarla. Lo que instalan la Play Store, el sistema, Apx o el modo rápido no se toca. |
| **Órdenes verificadas** | El instalador del contenedor tiene que recibir órdenes del perfil personal, así que cualquier app de dentro podría imitarlas. Solo acepta las de «aislar» si cada archivo está en `/data/app` (donde solo escribe el sistema), el APK es de verdad del paquete que dice la orden y sus piezas están en la misma carpeta. Las de «instalar archivo» solo valen si vienen del gestor de Apx. |
| **APKs de otras apps** | Cualquier app del teléfono puede mandarle un APK a Apx. Nunca se instala sin tu confirmación. |
| **La llave de adb no sale del teléfono** | La llave del modo rápido da control de adb sobre el teléfono. Queda fuera de la copia de seguridad de Google y de la transferencia a otro teléfono (que en Android 12+ ocurre aunque la copia esté desactivada). Copiarla tampoco serviría: otro teléfono no confía en ella. |

## Cómo usarlo

1. Abre Apx y pulsa **Crear contenedor**. Sigue el asistente de Android.
2. Activa el **modo rápido**: toca «Modo rápido desactivado» → **Emparejar** →
   activa *Depuración inalámbrica* → *Vincular dispositivo con un código de vinculación* →
   escribe el código en la notificación de Apx.
3. En la pestaña **Instalar**, pulsa **Aislar** en la app que quieras.
4. Tus apps aisladas aparecen en **Aisladas** y en el launcher con el maletín.
5. Ajusta la privacidad en **Gestionar → Privacidad**, y los permisos de cada app en **Gestionar → (app) → Permisos**.
6. Para instalar un APK que tengas en el teléfono: pulsa **Instalar APK**, o ábrelo desde tu gestor de archivos y elige **Apx**. Si el selector se abre en la pestaña «Trabajo», cambia a «Personal».

## Qué aísla el contenedor y qué no

**Separado de tu perfil personal:** los datos y archivos de las apps, el almacenamiento (Descargas, Fotos…), las cuentas y la lista de apps instaladas. Una app del contenedor no ve lo que tienes fuera.

**No separado:**
- **El hardware**: cámara, micrófono, ubicación y sensores son los mismos. Una app con permiso los usa igual que fuera.
- **La red**: misma wifi y misma IP. Puede enviar fuera lo que consiga y ver otros aparatos de tu red.
- **El teléfono**: una app puede deducir que está en el mismo teléfono que otra. El contenedor separa tus datos, no te hace anónimo.
- **Las apps del contenedor entre sí**: es una sola burbuja compartida, no una por app. Cada app protege sus datos privados, pero el almacenamiento, las cuentas y los contactos del contenedor son comunes.
- **Un fallo del propio Android**: el contenedor comparte el sistema con tu perfil personal. Un malware que explote un fallo del sistema podría salir de él.

**Abierto de serie hasta que lo bloquees** en Gestionar → Privacidad: copiar y pegar entre perfiles, compartir hacia el contenedor y ver sus contactos desde fuera.

**Y hay que confiar en Apx**: administra el contenedor y, con el modo rápido, tiene permisos de adb sobre todo el teléfono.

### Probar un APK de origen desconocido
El contenedor es mucho mejor que tu perfil personal para esto, pero no es una caja fuerte.
1. Súbelo antes a [VirusTotal](https://www.virustotal.com).
2. Cuando Apx pregunte por Play Protect, elige **Mantener revisión**.
3. Activa las reglas de privacidad y no tengas cuentas importantes dentro del contenedor.
4. Bloquea en Permisos todo lo que no necesite. **Nunca** le des mostrarse sobre otras apps, accesibilidad, administrador del dispositivo, VPN ni acceso a notificaciones.
5. Al acabar, apaga la depuración inalámbrica y pausa el contenedor. Si hace algo raro, elimina el contenedor entero.

Para algo que de verdad sospeches que es malware, usa un teléfono aparte o un emulador.

## El contenedor en los Ajustes del teléfono

- Se llama **«Apx»**. Para Android es un usuario más (en el teléfono de pruebas, el `10`) de tipo *perfil administrado*.
- **Ajustes → Cuentas y sincronización**, al final: sección **«Trabajo — Administrado por Apx»**, con *Agregar cuenta* (cuentas solo dentro del contenedor), *Configuración del perfil de trabajo* y *Eliminar perfil de trabajo*. Arriba está el interruptor *Sincronizar datos de trabajo*.
- En el **cajón de apps**, la pestaña **Trabajo** muestra todas las apps del contenedor.

### Desinstalar Apx no borra el contenedor
El contenedor no vive dentro de Apx: es un usuario aparte. Si desinstalas Apx del perfil personal, el contenedor sigue con sus apps y datos, y la Apx de dentro sigue administrándolo (Android no deja quitarla mientras lo sea). Para borrarlo todo, en este orden:
1. **Eliminar el contenedor**: Apx → Gestionar → ⋮ → *Eliminar contenedor*, o *Eliminar perfil de trabajo* en Ajustes.
2. **Desinstalar Apx.**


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
| `pm install-commit` se queda colgado con APK grandes | **Play Protect** verifica toda instalación por adb y no contesta; medido: 35 MB → +5 min colgado frente a 2 s sin verificar. HyperOS no admite `--skip-verification` | Si el usuario lo elige, desactivar `verifier_verify_adb_installs` solo durante la instalación y restaurarlo siempre (el valor original se guarda antes, por si el proceso muere a medias) |
| El selector de APK dice «No se pueden seleccionar archivos trabajo» | El selector del sistema recuerda la pestaña de perfil y se queda en «Trabajo», donde una app personal no puede leer | Aceptar el APK directamente desde el gestor de archivos (`ACTION_VIEW`/`ACTION_SEND`), sin pasar por el selector |

## Estructura del código

```
app/src/main/java/io/github/velasquez_ldr/apx/
├── Container.kt              Configuración del contenedor (perfil de trabajo) e intents de instalación
├── ApxAdminReceiver.kt       Recibe el fin del aprovisionamiento
├── ProvisioningActivities.kt Pasos del asistente de Android (modo y cumplimiento de políticas)
├── MainActivity.kt           Pantalla principal (perfil personal): aislar, instalar APK, pausar, modo rápido
├── ManagerActivity.kt        Gestor dentro del contenedor: congelar, Play Store, permisos, desinstalar
├── PrivacyActivity.kt        Pantalla de privacidad del contenedor
├── Privacy.kt                Reglas de privacidad y permisos por app
├── CommandActivity.kt        Recibe órdenes en el contenedor, las verifica e instala con PackageInstaller
├── ApkInstaller.kt           Sesiones de PackageInstaller + receptor del resultado
├── LocalAdb.kt               Modo rápido: conexión adb local, identidad (clave + certificado), comandos pm,
│                             revisión de Play Protect y permiso de instalación del contenedor
├── Siblings.kt               Vigila que ninguna app del contenedor instale a sus «hermanos»
├── PairingService.kt         Emparejamiento: notificación con el código + búsqueda mDNS del puerto
├── AppAdapter.kt             Listas de apps (cuadrícula, instalar, gestionar)
├── Tour.kt                   Tutorial guiado (capa oscura con círculo de luz)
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

### Depurar
```bash
adb logcat -s ApxAdb ApxCommand ApxSiblings ApxContainer
```
`ApxAdb` registra cada comando del modo rápido con su código de salida y el mensaje real de `pm` (incluidos los errores, que `pm` escribe por stderr), p. ej. `pm install-commit 123 -> rc=0 Success`.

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
- La **vigilancia de «hermanos»** solo revisa al abrir el gestor del contenedor: Android ya no avisa a las apps cuando se instala algo. Además puede congelar por error una app aislada que en tu perfil personal instalaste desde otra app que también está en el contenedor (p. ej. un APK bajado con un navegador que también tienes dentro). Basta con aprobarla una vez.
- No se ha probado la **Play Store del contenedor con el bloqueo de instalaciones** activo. Debería funcionar, porque es una app del sistema y no cuenta como fuente desconocida.

## Firma y publicación

⚠️ **El contenedor está ligado a la firma y al paquete de Apx** (`io.github.velasquez_ldr.apx`).
Si cualquiera de los dos cambia, Android no deja actualizar la app sin borrar antes el contenedor.

- Desde la versión 1.1 el paquete es `io.github.velasquez_ldr.apx`. Quien tuviera la 1.0 (`com.example.apx`) debe eliminar el contenedor, desinstalarla e instalar la nueva: para Android son apps distintas.
- Pendiente: firmar las versiones publicadas con una clave de release propia, en vez de la de *debug*.

## Aviso de seguridad

Apx es una herramienta potente. Antes de usarla, conviene saber qué hace:

- **Administra el contenedor** (es su *propietario*): puede instalar, congelar y borrar apps dentro, y fijar sus permisos.
- **El modo rápido le da permisos de adb sobre todo el teléfono** (los mismos que un ordenador conectado por USB). Los usa solo para los comandos que se describen aquí; todos quedan en el registro con la etiqueta `ApxAdb`.
- **Puede encender y apagar la depuración inalámbrica** (si se le concede, ver *Encendido automático*). Solo la deja encendida mientras la usa.
- **Puede desactivar Play Protect durante una instalación** por adb, solo si tú lo eliges, y lo restaura siempre al terminar.
- **No envía nada a internet.** El único tráfico de red es local, entre Apx y el adb del propio teléfono.

El contenedor **reduce** el riesgo de una app dudosa, pero **no lo elimina** (ver [Qué aísla el contenedor y qué no](#qué-aísla-el-contenedor-y-qué-no)). Se ofrece **sin ninguna garantía**, como indica la licencia: úsala bajo tu responsabilidad.

## Licencia

Apx es software libre bajo la [GNU General Public License v3.0](LICENSE): puedes usarlo, estudiarlo, modificarlo y compartirlo, siempre que las versiones modificadas se publiquen también con su código fuente y bajo la misma licencia.

Usa [libadb-android](https://github.com/MuntashirAkon/libadb-android) (GPL-3.0-or-later o Apache-2.0), [Conscrypt](https://github.com/google/conscrypt) (Apache-2.0) y [Bouncy Castle](https://www.bouncycastle.org/licence.html) (licencia MIT).

## Ideas pendientes

- **Grupos** dentro del contenedor («Trabajo», «Redes», «Juegos») con congelado automático.
- **Pausa programada** del contenedor (por horario o al bloquear la pantalla).
- **Botón en ajustes rápidos** para pausar o reanudar.
- **Contenedores extra** mediante usuarios secundarios, con el modo rápido; entre ellos, un **contenedor desechable** para probar apps dudosas y borrarlo después.
- Que la tarjeta «Instalar APK» del gestor use también el modo rápido (evitaría la confirmación del instalador del sistema), y unificar las tres vías de instalación en una sola pieza con los mismos mensajes.
- Limpiar el canal de filtros entre perfiles que HyperOS ignora.
- **Información del contenedor** en el gestor: nombre, fecha de creación y protecciones activas.

### Seguridad
- Quitar a cada app nueva el permiso de **mostrarse sobre otras apps** (por adb; la restricción general quizá no esté disponible para un perfil).
- **Cortafuegos**: VPN local obligatoria para el contenedor que decida qué apps tienen internet, para probar apps sin conexión.
- Botón **«Comprobar en VirusTotal»** en la confirmación de instalación (solo se envía la huella del APK).
- **Tiempo máximo** también para cada comando de adb (la conexión ya lo tiene), y comprobar que la conexión está viva de verdad.

### Calidad
- Pruebas: la lógica de leer la salida de `pm`, el número de usuario y los intents de APK se puede probar sin teléfono. Y una lista de pruebas manuales en el teléfono real.
- Activar la optimización del código (R8) en el *release*.
- Separar `MainActivity` (modo rápido, instalación y permisos en piezas propias), listas que no pierdan el scroll al actualizarse, descripciones para el lector de pantalla y traducción al inglés.
