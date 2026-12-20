# Conectar tu propio dot

[English](README.md) · [Volver a la app](../README.es.md)

La app funciona sin cuenta. Para recibir respuestas necesitas un dot, un sitio privado de ChatGPT con un plugin personal, suscripciones a [eventos MCP](https://developers.openai.com/plugins/build/mcp-events) y un token de servicio de ese sitio. Si tu cuenta no ofrece alguna de estas funciones, usa el modo local. Mantén el sitio privado. No copies cookies ni uses una clave de la API.

## Preparar los archivos

Desde la raíz del código fuente, usa Python 3.10 o posterior y Node.js 24.12 o posterior. Elige una carpeta nueva fuera del repositorio.

```sh
python3 relay/prepare.py ../weardots-privado
(cd ../weardots-privado && node --test tests/*.test.mjs)
```

Así puedes enviar texto. Las grabaciones se guardan en el reloj. Para enviar también el audio original y una transcripción experimental, lee las [notas de voz](speech/README.md), instala Zig 0.15.2 y prepara otra carpeta.

```sh
python3 relay/prepare.py ../weardots-voz --speech
(cd ../weardots-voz && node --test tests/*.test.mjs)
```

## Configurar el sitio

Usa un sitio nuevo, vacío y accesible solo para ti. La carpeta generada contiene los archivos que debes integrar en la plantilla de Sites. Puedes pedirle a tu asistente de Sites lo siguiente.

> Crea un sitio privado de ChatGPT para mi reloj WearDots. Solo yo debo tener acceso. Usa la carpeta preparada y conserva el identificador y las herramientas de la plantilla. Activa MCP y una base de datos D1 con el nombre DB. Usa worker/index.ts, db/schema.ts y la migración de drizzle. Si están presentes public/oido y worker/voice.wasm, sirve los modelos mediante ASSETS e importa el módulo WASM. No muestres secretos ni los escribas en archivos o mensajes. Si falta el acceso privado o el token de servicio, detente. Comprueba el acceso, la compilación, las herramientas y la migración antes de conectar el reloj.

En la gestión de secretos del sitio crea dos valores aleatorios distintos de 32 bytes codificados en Base64 estándar. Usa un gestor de contraseñas o un canal privado para manejarlos.

- **WRIST_VAULT** se queda exclusivamente en el sitio.
- **WRIST_DEVICE** también se usa para vincular el reloj.
- **Token de servicio del sitio** se introduce en el segundo campo oculto durante la vinculación.

El sitio debe estar dedicado al reloj. El servidor confía en la identidad que entrega la pasarela privada de Sites. No lo expongas como un servidor público. Publica con acceso restringido a tu cuenta. Instala el plugin privado y comprueba que ofrece `watch_status`, `reply_to_watch` y, si elegiste voz, `read_watch_audio`.

## Suscribir y vincular

Envía este mensaje una vez a tu dot.

> Conecta WearDots a mi reloj. Suscríbete a wrist.message. Para cada mensaje, usa reply_to_watch con el mismo request_id y responde en mi idioma. Si llega una nota de voz, usa read_watch_audio solo para esa nota si está disponible. Pregúntame si no se entiende. Confirma conmigo antes de realizar acciones externas. Comprueba watch_status al terminar.

Revisa los permisos que aparezcan. La suscripción puede vencer. Si pasa, pídele al dot que la renueve.

1. Verifica tu reloj en `adb devices -l`. Desde la raíz del proyecto ejecuta `python3 tools/pair.py --serial SERIAL --verify-only` con el identificador correcto. Para una compilación de desarrollo añade `--dev`.
2. Toca **En el reloj ⚙ → Conectar mi dot**. Deja esa pantalla abierta. La ventana de vinculación dura dos minutos y admite un solo intento.
3. Ejecuta `python3 tools/pair.py --serial SERIAL`. Escribe el origen HTTPS de tu sitio, sin ruta. Introduce `WRIST_DEVICE` y el token de servicio en los campos ocultos. Nunca los pegues en un comando, un chat ni un reporte.
4. Comprueba el dominio completo en el reloj. Si es tu sitio, toca **Vincular**. El reloj verifica la suscripción antes de guardar el vínculo. Los avisos son opcionales. Desactiva la depuración inalámbrica al terminar.

Prueba un mensaje sencillo, por ejemplo «Respóndeme Reloj listo». Pulsa ✓ y elige **Enviar a mi dot**. Abre la bandeja para ver la respuesta. Después puedes apagar la computadora.

Si aparece **Sin confirmar**, actualiza el mensaje pendiente antes de volver a enviarlo. Si activaste el audio más tarde, usa **Ajustes → Revisar enlace**. Desconectar el reloj elimina el vínculo local. Para revocar el acceso al sitio también debes cancelar la suscripción, revocar el token y cambiar el secreto del dispositivo.
