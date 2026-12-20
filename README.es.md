# Dots en Wear OS

Quería hablar con mi dot desde mi Galaxy Watch4, así que hice **WearDots**. Puedes grabar notas sin conexión, leer respuestas en español e inglés y conectar tu propio dot mediante un sitio privado.

**[Probar la demo](https://takove.github.io/dots-on-wear-os/?lang=es)** · [APK y sumas de verificación](https://github.com/takove/dots-on-wear-os/releases/tag/v0.1.0) · [Instalar](#instalar-en-el-reloj) · [Conectar tu dot](relay/README.es.md) · [English](README.md)

<p>
  <img src="docs/screens/es-home.png" width="215" alt="Inicio de WearDots con el teclado, el micrófono y la bandeja">
  <img src="docs/screens/es-review.png" width="215" alt="Revisar una nota de voz antes de guardarla">
  <img src="docs/screens/es-reader.png" width="215" alt="Ejemplo de una respuesta en inglés y español">
</p>

Las capturas son de la app para Android en un emulador redondo. La grabación se hizo con una señal de prueba y la respuesta es de ejemplo.

## Probar sin reloj

[Abre la demo](https://takove.github.io/dots-on-wear-os/?lang=es) y toca **Ver una conversación** para seguir un intercambio de ejemplo. Para probar una nota local, toca el micrófono, detén la animación, pulsa ✓ y abre la bandeja. Toca el personaje para ver la lectura bilingüe. La demo es silenciosa. No accede al micrófono ni envía mensajes. Si recargas la página, se borra lo que escribiste.

También puedes [descargar el paquete completo](https://github.com/takove/dots-on-wear-os/releases/download/v0.1.0/Dots-on-Wear-OS-0.1.0.zip), descomprimirlo y abrir `Demo.html` sin conexión. Incluye el APK, el código fuente y las guías de configuración.

## Instalar en el reloj

Necesitas Wear OS 3 o posterior, una computadora y [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools?hl=es-419).

1. Descarga [WearDots-0.1.0.apk](https://github.com/takove/dots-on-wear-os/releases/download/v0.1.0/WearDots-0.1.0.apk) y [SHA256SUMS](https://github.com/takove/dots-on-wear-os/releases/download/v0.1.0/SHA256SUMS) de la [misma versión](https://github.com/takove/dots-on-wear-os/releases/tag/v0.1.0). Comprueba que el SHA-256 del APK coincida antes de instalarlo. En macOS usa `shasum -a 256 WearDots-0.1.0.apk`. En Linux usa `sha256sum WearDots-0.1.0.apk`. En Windows usa `Get-FileHash .\WearDots-0.1.0.apk`.
2. En una red de confianza, activa la [depuración inalámbrica en el reloj](https://developer.android.com/training/wearables/get-started/debugging?hl=es-419). Si hace falta, toca **Vincular nuevo dispositivo**, ejecuta `adb pair IP:PUERTO_DE_VINCULACION` y escribe el código cuando ADB lo pida. Vuelve a la pantalla anterior para ver el puerto de conexión.
3. Cambia los datos en mayúsculas por los del reloj. Usa el identificador que aparece en `adb devices -l` y confirma que la lista de funciones contiene `android.hardware.type.watch` antes de instalar el APK.

```sh
adb connect IP:PUERTO_DE_CONEXION
adb devices -l
adb -s SERIAL shell pm list features
adb -s SERIAL install -r WearDots-0.1.0.apk
```

4. Abre **WearDots**. Cuando termines la configuración, desactiva la depuración inalámbrica.

## Qué puedes hacer

- **Sin cuenta** puedes escribir, grabar hasta 20 segundos, escuchar la grabación, guardarla o borrarla. La app conserva hasta 12 notas en el reloj.
- **Con las voces instaladas** puedes escuchar texto en español e inglés. Toca el encabezado de la lectura para cambiar el idioma. La voz es la del lector del reloj.
- **Con tu propio dot** puedes enviar texto y recibir respuestas. Necesitas [configurar un sitio privado](relay/README.es.md) una vez. Después, puedes apagar la computadora. Para enviar el audio original, tu sitio necesita la opción experimental de voz.

La opción **Guardar aquí** nunca envía una nota. Si eliges **Enviar a mi dot**, el reloj busca la respuesta durante 90 segundos. Puedes permitir un aviso sin vista previa o abrir el mensaje pendiente y actualizarlo más tarde.

Esta versión de prueba no incluye llamadas en vivo ni sincroniza el historial de ChatGPT. No contiene la cuenta del autor. Las pruebas se hicieron en un emulador con el canal de mensajes simulado. Falta confirmar el uso con otra cuenta real y el altavoz de un reloj físico.

Para compilar la aplicación, consulta las [instrucciones de desarrollo](README.md#build-and-test). Si encuentras un problema, comparte el modelo, la versión de Wear OS, el idioma y el paso que falló. Evita incluir mensajes, grabaciones, direcciones privadas o códigos.

Proyecto independiente, sin afiliación con OpenAI, Google ni Samsung.
