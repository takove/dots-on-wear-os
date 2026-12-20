# Dots en Wear OS

Quería hablar con mi dot desde el Galaxy Watch4 con la computadora apagada. Ya puedo mandarle una nota de voz, bajar la muñeca y tocar la respuesta para escucharla en inglés o en español. Para las llamadas en vivo todavía necesito la Mac.

**[Probar la demo](https://takove.github.io/dots-on-wear-os/?lang=es)** · [Descargar el kit](https://github.com/takove/dots-on-wear-os/releases/download/v0.2.0/Dots-on-Wear-OS-0.2.0.zip) · [APK y verificación](https://github.com/takove/dots-on-wear-os/releases/tag/v0.2.0) · [English](README.md)

<p>
  <img src="docs/screens/es-home.png" width="22%" alt="Inicio con el personaje Lime">
  <img src="docs/screens/es-voice.png" width="22%" alt="Controles para escuchar, borrar y enviar un audio">
  <img src="docs/screens/es-chat.png" width="22%" alt="Conversación de ejemplo sobre un café">
  <img src="docs/screens/es-looks.png" width="22%" alt="Los siete diseños disponibles en el reloj">
</p>

Capturas del emulador de Wear OS con mensajes y audio de prueba. La demo web es silenciosa y no pide acceso a tu micrófono ni a tu cuenta.

## Con Codex

En la [demo](https://takove.github.io/dots-on-wear-os/?lang=es), elige una cara, toca **Usar Codex** y marca qué te interesa. Pega la instrucción en Codex en la computadora que usarás para vincular el reloj. También puedes copiar esto.

> Configura WearDots en mi reloj desde https://github.com/takove/dots-on-wear-os/tree/v0.2.0. Lee AGENTS.md y SETUP.md y ejecuta python3 setup.py doctor --json. Usa el instalador incluido y adáptalo a mis dispositivos. Quiero mandar mensajes y notas de voz con la computadora apagada. No me pidas contraseñas ni códigos por chat. Consúltame antes de crear un sitio privado, cambiar el audio o enviar algo. Comprueba qué funciona y dime si falta algo que solo yo pueda hacer.

## Qué necesitas

| Para qué | Qué hace falta |
| --- | --- |
| Guardar y reproducir hasta 12 notas de texto o de voz | Solo la app. Las notas locales se quedan en el reloj. |
| Chatear con la computadora apagada | Internet en el reloj y un [sitio privado de ChatGPT](relay/README.es.md) con un plugin al que se pueda suscribir tu dot. |
| Enviar el audio original | Activar la opción de voz del sitio. Admite inglés y español, hasta 20 segundos por nota. Puedes escucharla antes de enviarla. |
| Ver el chat reciente de ChatGPT y responder ahí | El [puente para Mac](mac/README.md#en-español), una pestaña de Chrome con tu dot y la misma red Wi-Fi. |
| Llamar | La Mac activa con el puente configurado para llamadas, el botón de llamada disponible, BlackHole 2ch y SwitchAudioSource. |
| Usar la esfera | Wear OS 4 o posterior. Actívala desde el selector de esferas. |

**Reloj y ChatGPT tienen historiales separados.** Toca la hora dentro del chat para elegir. Reloj usa tu plugin privado. ChatGPT muestra los mensajes recientes de la pestaña elegida en Chrome. Cambiar el aspecto del personaje no cambia el destinatario.

## Instalación manual

1. Necesitas Wear OS 3 o posterior y Python 3.10 o posterior. Conecta el reloj y la computadora a la misma red de confianza. [Descarga el kit](https://github.com/takove/dots-on-wear-os/releases/download/v0.2.0/Dots-on-Wear-OS-0.2.0.zip), descomprímelo y abre una terminal en la carpeta que contiene `setup.py`.
2. En el reloj, abre **Ajustes → Acerca del reloj → Información de software**. Si aún no aparecen las opciones de desarrollador, toca varias veces la versión del software. En otros modelos se llama número de compilación.
3. En **Opciones de desarrollador**, activa la depuración ADB y la inalámbrica. Toca **Vincular nuevo dispositivo**. Deja esa pantalla abierta.
4. Ejecuta `python3 setup.py start`. En Windows usa `py -3 setup.py start`. Si falta ADB, el programa te ofrece las herramientas oficiales de Android y te muestra la licencia. Ingresa el código temporal solo en tu terminal. El puerto de vinculación y el de conexión suelen ser distintos.
5. Confirma el reloj correcto. Si ya usas la versión 0.1.0, instala encima para conservar las notas. El comando verifica la app y la esfera compatible. Puedes elegir la esfera después.
6. Para enviar mensajes sin la Mac, sigue la [guía del sitio privado](relay/README.es.md). Para ver tu chat reciente o llamar, sigue la [guía de la Mac](mac/README.md#en-español). Puedes usar las dos opciones.
7. Al terminar, desactiva la depuración inalámbrica y ADB si los activaste para esto.

Si ya estás conectado por ADB, `python3 setup.py doctor` muestra el estado. Puedes personalizar con `python3 setup.py personalize --name Luna --look nova --language auto` y confirmar en el reloj. El nombre es local. Elige entre `lime`, `pearl`, `tide`, `bloom`, `ember`, `nova` y `pip`.

## En la muñeca

- Mantén pulsado el personaje o desliza hacia arriba para cambiar de diseño. Tócalo para conectar tu dot o abrir el chat.
- En Reloj con audio, toca el micrófono para grabar. Mantenlo pulsado para dictar texto. Puedes invertir los gestos en Ajustes.
- Toca una respuesta para leerla o escucharla. **Oír respuesta** usa una voz instalada en el reloj. **Sonido y avisos** permite ajustar el volumen y activar el modo noche durante una hora.
- Con los avisos activos, el reloj busca la respuesta durante 90 segundos. Mantén pulsada la hora en el chat para actualizar. Si ves **Sin confirmar**, revisa antes de volver a enviar.
- El teléfono abre los controles de llamada. Pulsa el botón verde para llamar. Ajusta el volumen con el altavoz o el bisel giratorio si tu reloj lo admite.

WearDots es un proyecto independiente en pruebas, con ilustraciones propias. Cada persona usa su cuenta y su conexión. El acceso a Sites, plugins y llamadas depende de la cuenta. El puente puede dejar de funcionar si cambia la web.

[Instalación detallada en inglés](SETUP.md) · [Privacidad](SECURITY.md) · [Pruebas](DEVELOPMENT.md) · [Créditos](THIRD_PARTY.md) · [Licencia MIT](LICENSE)
