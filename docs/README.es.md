# Galaxy Reload

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [**Español**](README.es.md)

Galaxy Reload recarga únicamente SystemUI mientras la pantalla está encendida y el dispositivo está desbloqueado. El hook de Vector integrado conserva la sesión desbloqueada sin modificar credenciales ni ajustes de bloqueo.

## Requisitos

- Un Galaxy con acceso root y Android 16 (API 36) o posterior (`arm64-v8a`, `minSdk = 36`, `targetSdk = 37`). Usa la cuenta de propietario de Android.
- Una compilación de SystemUI que supere las comprobaciones estructurales de las clases, métodos y campos necesarios.
- Vector con soporte para libxposed API 102.

Tras una actualización del sistema, Galaxy Reload utiliza DexKit y comprobaciones en tiempo de ejecución para localizar dinámicamente el código de la pantalla de bloqueo necesario para mantener la sesión desbloqueada, y almacena en caché el resultado de compatibilidad de SystemUI.

## Instalación y uso

1. Instala el APK de lanzamiento firmado desde [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) o [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases). Para actualizar, instala un APK con la misma firma sobre la app existente.
2. Activa Galaxy Reload en Vector y añade SystemUI a su ámbito.
3. Enciende la pantalla, desbloquea el dispositivo y toca **Comprobar acceso root** en la pestaña **Recargar** de Galaxy Reload, concediendo permiso en tu gestor root.
4. Comprueba la compatibilidad y toca **Recargar SystemUI**.

Durante una recarga normal, Galaxy Reload rechaza conservar la sesión desbloqueada si el dispositivo está bloqueado, la pantalla está apagada o se requiere autenticación fuerte (o si cualquiera de estas condiciones ocurre durante la operación). Si el traspaso falla, desbloquea manualmente.

## Protección contra fallos de SystemUI

La protección compartida contra fallos basada en `xposed-runtime-kit` pausa automáticamente los hooks tras **3 incidentes en 120 segundos**, contando tanto fallos de SystemUI como bloqueos en primer plano (ANR). Las recargas intencionadas iniciadas por Galaxy Reload no cuentan. El módulo también emplea el `InlineDeoptimizer` compartido para evitar pérdida de hooks por inlining de métodos en ART.

En la pestaña **Recargar**, toca **Comprobar estado de protección** para ver si los hooks están pausados. Para reanudarlos, toca **Restablecer estado de protección** y recarga SystemUI. Actualizar el módulo, SystemUI o el sistema operativo también levanta la pausa automáticamente en el siguiente inicio de SystemUI.

## Uso desde línea de comandos

En la pestaña **Comandos**, toca **Preparar comando** para crear `/data/local/tmp/galaxy-reload`. El comando apunta al APK instalado, por lo que sigue funcionando tras actualizaciones con la misma firma.

Ejemplo para comprobar la disponibilidad como root mediante ADB (para otras operaciones, sustituye `check` al final por un comando de la tabla):

```sh
adb shell "su -c '/data/local/tmp/galaxy-reload check'"
```

| Comando | Acción |
| --- | --- |
| `check` | Comprueba si es posible realizar una recarga normal sin recargar SystemUI. |
| `reload` | Ejecuta las mismas comprobaciones que la app y recarga SystemUI preservando la sesión desbloqueada. |
| `reload-locked` | Recarga SystemUI manteniendo la pantalla de bloqueo, sin crear solicitud de desbloqueo. |
| `guard-status` | Devuelve `GUARD_OK` únicamente cuando la supervisión y los hooks están confirmados en el proceso actual de SystemUI. |
| `reset-guard` | Borra el historial de fallos y levanta cualquier pausa. La supervisión activa continúa; los hooks pausados se reanudan al recargar SystemUI. |

`SETUP` en `check` confirma solo la estructura del APK. Si `reload` agota el tiempo de espera de 10 segundos, `RELOAD_TIMEOUT` indica que no se pudo confirmar el nuevo proceso de SystemUI y `UNLOCK_NEEDED` indica que arrancó pero no completó el traspaso de desbloqueo (desbloquea manualmente).

`reload-locked` requiere que el propietario de Android se haya autenticado al menos una vez desde el arranque, con la pantalla encendida y el dispositivo bloqueado. Si la operación es rechazada, revisa el motivo mostrado y vuelve a intentarlo al cumplir las condiciones.

## Apariencia y visor de licencias

La aplicación admite temas claro y oscuro de Material 3. En la pestaña **Acerca de**, activa o desactiva **Material You** para adaptar los colores al fondo de pantalla; si está desactivado o no es compatible, se usa el tema azul estándar.

Abre **Licencias de código abierto** en la pestaña **Acerca de** para buscar por biblioteca o licencia y copiar el texto completo en una interfaz unificada a pantalla completa.

## Idiomas compatibles

La aplicación es compatible con los siguientes 10 idiomas:

- 日本語 / English / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

En Android 13 y versiones posteriores, puedes elegir un idioma específico para la app en **Ajustes → Aplicaciones → Idiomas de las aplicaciones** (`android:localeConfig`).

## Tamaño del APK y uso de memoria

El hook permanece activo solo en el proceso principal de SystemUI y se desvincula de inmediato de los procesos auxiliares, incluidos los de captura de pantalla.

El APK de lanzamiento utiliza R8 para reducir código DEX y recursos e incluye solo bibliotecas nativas `arm64-v8a` y los recursos de los 10 idiomas compatibles, reduciendo el tamaño del APK y la memoria utilizada por el DEX residente en SystemUI.

## Compatibilidad de texto

La búsqueda de licencias y la visualización de versiones conservan el tratamiento retrocompatible de caracteres de espacio especiales.

## Desarrollo y licencias

- Consulta la [guía para desarrolladores (japonés)](development.md) y el [entorno de compilación](build-environment.md) para ver compilación, arquitectura y verificación.
- Informa de problemas en [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues) indicando modelo del dispositivo, versiones del sistema y de la app objetivo y pasos para reproducirlo.
- Consulta [LICENSE](../LICENSE) para la licencia de la app y los avisos de terceros integrados o incluidos para las dependencias.

Galaxy Reload no es una aplicación oficial de Samsung.

[Catálogo de apps de OneUI Mods](https://github.com/OneUI-Mods)

## Apoya el desarrollo

Si este proyecto te resulta útil, puedes apoyar mi trabajo a través de [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoya el desarrollo](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
