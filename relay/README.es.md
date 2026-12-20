# Habla con tu dot con la computadora apagada

[English](README.md) · [Instalación del reloj](../README.es.md#instalación-manual) · [Instrucciones para Codex](CODEX.md)

El reloj manda los mensajes a un sitio privado de ChatGPT en **tu cuenta**. Tu dot se suscribe a ese sitio. Una vez vinculado, el reloj solo necesita internet. Esta conversación tiene su propio historial. Para ver tu chat habitual de ChatGPT o llamar, usa el [puente para Mac](../mac/README.md#en-español).

## Con Codex

Después de instalar la app, abre en Codex la carpeta del kit en la computadora que usaste para vincular el reloj. Copia este pedido. Si prefieres solo texto, quita la frase sobre las notas de voz.

> Conecta mi reloj a mi propio dot para usarlo con la computadora apagada. Sigue AGENTS.md y relay/CODEX.md. Comprueba primero si mi cuenta permite crear un sitio privado con un plugin exclusivo para mí, eventos y un token de servicio. Incluye notas de voz en español e inglés. Consúltame antes de crear el sitio o el token. No pongas credenciales en el chat ni en el código. Muéstrame qué dirección debo comprobar en el reloj, dame el mensaje para mi dot y verifica la conexión después.

Necesitas un [dot](https://learn.chatgpt.com/docs/dots/channels) que pueda recibir [eventos de plugins](https://developers.openai.com/plugins/build/mcp-events) y acceso a esas funciones de Sites. Si falta alguna, puedes usar las notas locales o la conexión independiente de la Mac. Mantén el sitio privado. Nunca pegues en el chat contraseñas, cookies, códigos de vinculación ni secretos del sitio.

## Los pasos que vas a ver

1. **Preparar el sitio.** Codex crea contigo un proyecto Vinext vacío y privado fuera de la carpeta del kit. Conserva el ID del proyecto e instala sus dependencias. Desde el kit, elige uno de estos comandos y sustituye la ruta por la de ese proyecto. Usa Python 3.10+ y Node.js 24.12+. Para las notas de voz también necesitas Git y espacio para [Oído](speech/README.md).

   ```sh
   # Texto y dictado del sistema
   python3 setup.py site ../mi-reloj --starter

   # O añade el audio original en español e inglés
   python3 setup.py site ../mi-reloj --starter --speech --get-zig
   ```

   El instalador ejecuta las pruebas y comprueba los archivos antes de cambiarlos. Para probar el código localmente, omite `--starter` y usa una ruta que no exista. Este comando por sí solo no publica nada.

2. **Publicar en privado.** Codex sigue la [guía de conexión](CODEX.md) para configurar dos secretos distintos, la base de datos y el plugin. Comprueba que solo tú tengas acceso. El plugin incluye `watch_status` y `reply_to_watch`. La opción de voz añade `read_watch_audio`. No hace falta una clave de API adicional.

3. **Confirmar en el reloj.** Compara la dirección completa del sitio y toca **Confirmar**. El reloj se puede vincular antes de que se suscriba tu dot. Si administras los secretos por tu cuenta, ejecuta `python3 setup.py link` en una terminal privada. Escribe la dirección HTTPS, la credencial del reloj y el token del sitio cuando te los pida. Solo se verá la dirección. El secreto de cifrado se queda en el sitio.

4. **Conectar tu dot.** Conecta el plugin privado en tu cuenta de ChatGPT. Abre el sitio o ejecuta `python3 setup.py prompt --lang es`. Envía ese mensaje una vez a tu dot para que se suscriba a `wrist.message` y conteste en tu idioma. Decide tú qué permisos darle.

5. **Probar sin computadora.** Con el reloj encendido, ejecuta `python3 setup.py check`. Comprueba la suscripción y la opción de audio sin enviar mensajes. Desactiva la depuración inalámbrica. En el chat **Reloj**, envía algo como «Contesta con Reloj listo». Cuando llegue la respuesta, cierra la computadora y prueba una nota de voz corta si elegiste esa opción.

## Si algo cambia

- Si el reloj sigue esperando a tu dot, comprueba el plugin y pídele al mismo dot que renueve la suscripción. Puede durar hasta siete días antes de renovarse. Vuelve a ejecutar `check`.
- Si solo aparece el dictado, revisa que estés en **Reloj** y que el sitio tenga activa la opción de voz. El dictado manda texto.
- Si no aparece la confirmación de entrega, mantén pulsada la hora para consultar el recibo. Puede que el mensaje ya haya llegado.
- Si falta la alerta, revisa los permisos y el modo Noche. El reloj busca una respuesta hasta 90 segundos después de enviar.

Desvincular el reloj conserva las notas locales. Para revocar el acceso remoto, cancela la suscripción, revoca el token de servicio y cambia el secreto del dispositivo. Consulta [privacidad y retención](../SECURITY.md).
