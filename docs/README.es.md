# App Isolation Tools

[![GitHub stars](https://img.shields.io/github/stars/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=e0a500&label=stars)](https://github.com/Android-Mods-Tools/AppIsolationTools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/Android-Mods-Tools/AppIsolationTools/total?style=flat-square&color=007ec6)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)
[![GitHub release](https://img.shields.io/github/v/release/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=2da44e)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases/latest)
![Android 15–17](https://img.shields.io/badge/Android-15%E2%80%9317-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · Español

App Isolation Tools es un gestor para Android **exclusivo para root temporal con el gestor de arranque bloqueado (Locked Bootloader)**. Permite configurar el aislamiento por aplicación, comprobar si el motor está en ejecución e inspeccionar los montajes de los procesos de la aplicación objetivo.

## Cómo obtener la aplicación

Descarga el APK de lanzamiento desde [GitHub Releases](https://github.com/Android-Mods-Tools/AppIsolationTools/releases) o selecciona **App Isolation Tools** en [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager).

El APK de lanzamiento incluye dos componentes compilados a partir del [commit `6f0d4e9` del motor](https://github.com/Android-Mods-Tools/app-isolation-engine/commit/6f0d4e94adccab19d9f06a28528bc2d31b8c02cd). Puedes desplegar y actualizar ambos desde el gestor sin compilarlos por tu cuenta:

- El motor OnyxZygisk v1.09 modificado (`v1.09-isolation.1`)
- El módulo complementario `app_isolation_zn` para Zygisk Next (v1.1.0, mostrado como `1.1.0-6f0d4e9`)

## Requisitos y limitaciones

- Android 15 / 16 / 17 (API 35 o superior), ARM64. Esto incluye el arrows M08 con Android 16.
- Se requiere Zygisk Next u OnyxZygisk v1.09. OnyxZygisk tiene prioridad cuando ambos están activados.
- El gestor administra únicamente aplicaciones pertenecientes al usuario principal del dispositivo (usuario 0).

**No se admiten dispositivos con el gestor de arranque desbloqueado (BLU).** Con la [Android Key Attestation](https://source.android.com/docs/security/features/keystore/attestation) respaldada por hardware, un verificador puede detectar un gestor de arranque desbloqueado mediante los campos `deviceLocked` y `verifiedBootState` de `RootOfTrust`. El aislamiento de montajes y módulos no puede modificar esta atestación.

Incluso con el gestor de arranque bloqueado, no se garantiza que el aislamiento elimine todos los rastros de root ni que las comprobaciones de una aplicación concreta se superen.

## Cómo funciona el aislamiento

- **Aislamiento de montajes.** En ambos backends, `StrictClean` abarca los montajes OverlayFS de Hybrid Mount en `/system/lib64` y `/vendor/lib64`, así como los montajes identificados como relacionados con root bajo `/adb/*`. Sigue los enlaces `parent_id` para desmontar hijos antes que padres, realiza hasta tres pasadas y vuelve a escanear para comprobar si quedan objetivos pendientes.
- **Control de carga de módulos.** El motor OnyxZygisk modificado omite los módulos Classic y FN tanto en los procesos normales como en los procesos aislados de las aplicaciones seleccionadas. En Zygisk Next, el complemento se encarga de aislar los montajes.
- **Protección opcional de rutas.** En sistemas TempRoot compatibles, puedes usar SUSFS basado en LKM para ocultar las rutas propias de la herramienta.

El APK objetivo y sus comprobaciones permanecen intactos. La herramienta no hace hook en funciones Java, JNI ni nativas de la aplicación objetivo ni sustituye resultados de comprobación. El gestor no tiene permiso `INTERNET` ni servicio persistente en segundo plano.

## Comparativa de backends

| Backend | Cómo funciona | Alcance y advertencias |
| --- | --- | --- |
| OnyxZygisk v1.09 modificado | El motor controla la carga de módulos y `StrictClean`. | Cubre los procesos normales y aislados de las aplicaciones seleccionadas. Las demás aplicaciones conservan sus ajustes. |
| Zygisk Next sin modificar + complemento | `app_isolation_zn` aplica `StrictClean` según `policy.v1`. | Cubre las aplicaciones seleccionadas. Otros módulos de Zygisk pueden seguir cargándose según sus propios ajustes. |
| Zygisk Next sin modificar + integración con KernelSU | La aplicación de la DenyList y el aislamiento de montajes de KernelSU tienen alcances distintos. | El aislamiento de montajes de KernelSU afecta a todas las aplicaciones sin root con **Desmontar módulos** activado en KernelSU. Incluso aplicaciones no seleccionadas podrían perder acceso a controladores de GPU o módulos de audio. |

**La integración de montajes de KernelSU es de solo lectura en el gestor.** El gestor no registra ni anula el registro de montajes. **Diagnóstico** muestra los ajustes `memory_type`, `linker` y DenyList de Zygisk Next, junto con los contadores de sincronización con KernelSU durante el arranque actual. Estos contadores solo registran inscripciones de montaje y no permiten determinar si una aplicación concreta quedó aislada ni qué módulos se cargaron.

No existen pruebas comparativas de tiempo de inicio o consumo de memoria con el mismo dispositivo, aplicación y conjunto de módulos. La tabla describe el alcance y no afirma diferencias de rendimiento ni tasas garantizadas de bloqueo.

## Configuración inicial

Abre el gestor, concede acceso root y comprueba el backend detectado y su versión en **Diagnóstico**.

Cuando el gestor no puede confirmar el acceso root, muestra **Acceso root no disponible** en lugar de errores sin procesar de `su`. Concede permiso de superusuario a App Isolation Tools en tu gestor de root, como KernelSU, y toca **Comprobar de nuevo**.

### Zygisk Next

Instala Zygisk Next por separado. En la pestaña **Aplicaciones**, selecciona **Instalar módulo integrado** bajo **Motor del sistema**. Tras la instalación, guarda tu trabajo, toca **Reiniciar ahora** en la parte superior de la pantalla y confirma el reinicio del dispositivo.

La aplicación de la DenyList impide que el complemento se cargue en las aplicaciones listadas. Si aparece la tarjeta de advertencia de conflicto, puedes elegir **Cambiar a solo desmontar (just_umount)**. **Este cambio afecta a toda la DenyList.**

### OnyxZygisk v1.09

Selecciona **Preparar actualización del motor** para hacer una copia de seguridad de los archivos actuales y preparar el motor compatible. Guarda tu trabajo, elige **Activar motor · Reinicio suave** y confirma. Esto recarga a la vez el demonio y el framework de Android, cerrando las aplicaciones abiertas.

El gestor también reconoce un motor instalado directamente como preparado cuando los hashes SHA-256 de los archivos del módulo y del entorno de ejecución coinciden con las copias integradas. Instalar el motor directamente no crea una copia de seguridad de restauración en el gestor.

## Elegir una aplicación objetivo

1. Toca **Elegir aplicación objetivo** para abrir el selector a pantalla completa. Busca por nombre de aplicación o de paquete y filtra por **Aplicaciones de usuario**, **Aisladas** o **Todas**. **Todas** muestra las aplicaciones elegibles que Android permite ver al gestor.
2. Toca una aplicación para volver al gestor. Seleccionarla no modifica sus ajustes.
3. Activa o desactiva **Aislar en el próximo inicio** y confirma con **Aplicar a esta aplicación**. Solo se cierra la aplicación objetivo; el cambio surtirá efecto la próxima vez que la abras. No hace falta reinicio suave ni reiniciar el dispositivo.
4. Toca una fila en **Aplicaciones aisladas** para cambiar la aplicación mostrada sin modificar sus ajustes.

**Aislada** significa que hay una regla de aislamiento guardada. **Diagnóstico** muestra el estado de carga del motor, los procesos objetivo y el número de montajes OverlayFS del sistema. Abre la aplicación objetivo para verificar su comportamiento real.

## SUSFS basado en LKM en TempRoot

### Detección automática

La tarjeta de SUSFS aparece en **Aplicaciones** y **Diagnóstico** únicamente cuando `susfs_guard_lkm` está en ejecución (`live`) y KernelSU informa tanto `Supported` para SUSFS como la función `SUSFS_LKM_MODULES`. El gestor acepta un `ksud` mediante enlace simbólico solo si apunta a un archivo regular ejecutable dentro de `/data/adb`.

La tarjeta muestra la versión, las funciones clave activas y el recuento de rutas registradas frente al total de rutas existentes de la herramienta. Si el recuento no está disponible, muestra **Desconocido**. El recuento por sí solo no identifica quién registró una ruta ni qué puede ver cada aplicación.

La tarjeta de **Diagnóstico** es de solo lectura. El parche oficial del código fuente del kernel de KernelSU no es compatible. En dispositivos sin SUSFS la tarjeta no se muestra y la interfaz habitual se mantiene sin cambios.

### Proteger las rutas propias de la herramienta (opcional)

**Proteger rutas de la herramienta** aparece en la pestaña **Aplicaciones** cuando `CONFIG_KSU_SUSFS_SUS_PATH` está activado y el gestor puede leer y escribir en `/proc/susfs_path`.

- **Actívalo** y confirma para registrar individualmente en `/proc/susfs_path` cada ruta existente y aún no registrada de la tabla inferior (hasta cuatro rutas).
- **Desactívalo** para eliminar únicamente las rutas añadidas por el gestor durante el arranque actual. Utiliza el ID de arranque y su registro de adiciones para conservar registros manuales previos y reglas de otros módulos.
- **Resincronización.** Se ejecuta automáticamente como máximo una vez por sesión si el gestor detecta registros faltantes al abrirse, por ejemplo tras reiniciar el dispositivo con la protección activada. También puedes tocar **Sincronizar ahora** cuando falten registros.

### Recuperación automática de permisos de directorios

El gestor comprueba los permisos antes de cada operación con rutas y restaura los permisos seguros originales al finalizar, incluso si la operación falla. También vuelve a revisar los directorios al concluir cada activación, desactivación o sincronización. Si los permisos permiten escritura al grupo o a otros usuarios, como `0777`, restaura los valores predeterminados siguientes:

| Directorio | Valor predeterminado de recuperación |
| --- | --- |
| `/data/adb/app-isolation-tools` | `0700` |
| `/data/adb/onyxzygisk` | `0555` |
| `/data/adb/modules/onyxzygisk` | `0755` |
| `/data/adb/modules/app_isolation_zn` | `0755` |

## Actualizaciones y recuperación

El gestor busca actualizaciones al abrirse o al solicitar una comprobación de estado. Si la versión instalada difiere de la versión integrada, prepara automáticamente las actualizaciones elegibles. OnyxZygisk requiere un despliegue previo realizado por el gestor; en Zygisk Next, el complemento debe estar ya instalado y sin actualizaciones pendientes.

El gestor intenta una actualización automática como máximo una vez por backend y por sesión. Un Snackbar informa al completarse, y la tarjeta en la parte superior de **Aplicaciones** permanece visible con la acción necesaria para aplicarla. **Las actualizaciones nunca provocan un reinicio automático.** Tanto el reinicio suave como el reinicio del dispositivo requieren tu confirmación explícita.

- **Para desactivar el aislamiento de una aplicación**, apaga su interruptor de aislamiento y confirma. Si la aplicación ya fue desinstalada, selecciónala en la lista **Aplicaciones aisladas** y elige **Eliminar este registro**.
- **Restaurar política de aislamiento** crea una copia de seguridad del archivo de política dañado y conserva las reglas válidas y sin ambigüedad. Si no se puede recuperar ninguna, la política quedará vacía.
- **Zygisk Next** conserva tus ajustes de aislamiento al seleccionar **Eliminar módulo**. Esto elimina el complemento y cualquier archivo de actualización pendiente. Un complemento en ejecución se detiene tras reiniciar el dispositivo.
- **OnyxZygisk** ofrece **Restaurar motor anterior** para restaurar los archivos guardados manteniendo todas las reglas de aislamiento de aplicaciones. Si una actualización se interrumpió, realiza primero esta recuperación y luego podrás volver a preparar la actualización. La versión restaurada surte efecto al recargar el motor del sistema.

## Idiomas compatibles

La aplicación es compatible con 10 idiomas:

- English / 日本語 / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Admite la configuración de idioma por aplicación de Android 13 y versiones posteriores (`locales_config.xml`), lo que permite elegir el idioma de visualización de forma individual desde los Ajustes de Android.

## Código fuente y licencia

El [gestor](https://github.com/Android-Mods-Tools/AppIsolationTools) y el [motor](https://github.com/Android-Mods-Tools/app-isolation-engine) se publican bajo la licencia [AGPL-3.0](../LICENSE). El autor es ryuya0124. Abre **Acerca de** → **Licencias de código abierto** para consultar las licencias y avisos del OnyxZygisk original y de las dependencias.

[Documentación para desarrolladores](DEVELOPMENT.md) · [Entorno de compilación](build-environment.md) · [Instrucciones de lanzamiento](releasing.md)

## Apoya el desarrollo

Si este proyecto te resulta útil, puedes apoyar mi trabajo a través de [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoya el desarrollo](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
