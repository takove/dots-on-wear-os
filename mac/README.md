# Your existing ChatGPT conversation and calls

[En español](#en-español) · [Watch setup](../SETUP.md) · [Messages with the Mac off](../relay/README.md)

Choose this option for the recent conversation you already have with your dot in Chrome. The watch connects to your Mac on the same trusted Wi-Fi. Your Mac needs to stay awake with one copy of the chosen tab open. The private Site is optional and has its own history.

## Connect one tab

1. Install the watch app first. On the Mac use Google Chrome and Python 3.12, 3.13 or 3.14. From the release folder run `python3 setup.py doctor --goal mac`. For calls, read the next section before choosing the installer command.
2. For **chat only**, run `python3 setup.py mac`. This installs a private Python environment, a [Chrome native messaging host](https://developer.chrome.com/docs/extensions/develop/concepts/native-messaging) and a local extension. The installer asks the login Keychain to hold a Mac identity. It never installs audio drivers.
3. Open `chrome://extensions` in your regular Chrome profile. Enable **Developer mode** and click **Load unpacked**. Press ⌘⇧G and paste `~/Library/Application Support/WearDots/chrome-extension`. Review the requested permissions. Use this installed copy. It has a local identifier registered with Chrome.
4. Open your dot at its regular `https://chatgpt.com/dots/…` address in a single tab, with no query, fragment or extra path. Click **WearDots → Use this dot** in that tab. Sign in yourself if needed. Keep the editor empty. The bridge listens on the Mac's private network address, on port 18471 by default. Allow the local connection if prompted. Keep port forwarding off.
5. With the watch awake run `python3 setup.py pair-mac`. Compare **all 12 characters** of the fingerprint on the computer and the watch, then tap **Confirm**. Run `python3 setup.py doctor --goal mac` again. Open chat and tap the time to choose **ChatGPT**. Check that the recent messages belong to the right conversation before sending. Turn off wireless debugging.

The bridge can read the recent messages rendered in the selected tab and submit a draft you send from the watch. It does not import an entire history. Optional Mac alerts need that tab and a running watch service. If the status is **Unconfirmed**, check the conversation before trying again.

## Add live calls

Calls need macOS 14.2+, a working **Call** button in your dot's tab, [BlackHole 2ch](https://github.com/ExistentialAudio/BlackHole) and [SwitchAudioSource](https://github.com/deweller/switchaudio-osx). The latter must be in `/opt/homebrew/bin` or `/usr/local/bin`. Follow the projects' own instructions and review their permissions. Ordinary Mac chat works without either tool.

**During a call the bridge can temporarily switch your Mac's default microphone to BlackHole 2ch.** This can affect other apps using the default input. End other recordings first. The bridge checks for a busy microphone, targets the selected call and tries to restore the previous input on hangup. It respects a different manual selection. It does not change Mac speaker volume.

- If the bridge is running, hang up and choose **Pause Mac bridge** from the extension.
- Run `python3 setup.py doctor --goal calls`. If you accept temporary input switching, use `python3 setup.py mac --calls` in place of the chat-only install command. For an existing extension click **Reload** on its card in `chrome://extensions`. Reopen the intended tab and choose **Use this dot**. A matching existing pairing is preserved.
- Run `python3 setup.py doctor --goal calls` again. Check the watch's phone screen. Grant microphone access on the watch and in Chrome yourself when needed. The green control starts a real call. Confirm that both sides hear each other. Adjust call volume on the watch. Hang up and check the Mac input.
- If a call ended unexpectedly and the previous input didn't return, close the call, pause the bridge and run `python3 setup.py recover-mic`. If necessary choose your normal input in **System Settings → Sound**. Never leave BlackHole selected just to make a future call work.

## Pause, change or remove

| Situation | Action |
| --- | --- |
| No connection | Check the same Wi-Fi, awake Mac, one selected tab, extension access and local firewall. A VPN or guest network may isolate devices. Use `--address` with the Mac's private Wi-Fi IPv4 if automatic detection chose the wrong adapter. |
| Chat works, calls do not | Check the website's call control, audio tools and Chrome permissions. Reload the tab and extension after an update. Page changes can break these controls. |
| Stop using the Mac | Hang up, then choose **Pause Mac bridge**. The independent Watch route still works. |
| Disable calls | Pause, run `python3 setup.py mac` without the calls flag, reload and select the same tab again. |
| Change dot, change Mac address or revoke a lost watch | Pause, disconnect the Mac link on the watch if available, then run `python3 setup.py mac --reset`. Include `--calls` if desired. This replaces the old identity. Reload, select the intended dot and pair again. |

To uninstall, hang up, recover any pending input change, disconnect on the watch and remove the extension. Remove only the WearDots host manifest at `~/Library/Application Support/Google/Chrome/NativeMessagingHosts/dev.takove.weardots.json`, the `~/Library/Application Support/WearDots` folder and the `dev.takove.weardots` Keychain item named `paired-watch-v1`. Local bridge state lives in `~/.weardots`. Keep `platform-tools` there if you use its ADB. Leave other Chrome hosts, shared audio tools and browser settings alone.

## En español

Elige esta opción para ver los últimos mensajes del chat que ya tienes con tu dot o para llamar. La Mac tiene que estar activa, en la misma red Wi-Fi de confianza que el reloj, con una sola pestaña del chat abierta. El [sitio privado](../relay/README.es.md) es independiente.

1. Instala la app del reloj. En la Mac necesitas Google Chrome y Python 3.12, 3.13 o 3.14. Ejecuta `python3 setup.py doctor --goal mac` desde la carpeta del kit.
2. Para el chat, ejecuta `python3 setup.py mac`. Se instala el puente local y se guarda su identidad en el llavero de tu usuario. Para las llamadas lee el párrafo siguiente antes de instalar.
3. Abre `chrome://extensions`, activa **Modo de desarrollador** y elige **Cargar descomprimida**. Con ⌘⇧G abre `~/Library/Application Support/WearDots/chrome-extension`. Revisa los permisos.
4. Abre el chat de tu dot en una sola pestaña normal de Chrome. Pulsa **WearDots → Usar este dot**. Deja el editor vacío. Permite la conexión de red local si corresponde. No expongas el puerto a internet.
5. Ejecuta `python3 setup.py pair-mac`. Compara los 12 caracteres en ambos dispositivos y toca **Confirmar**. En el chat del reloj, toca la hora y elige **ChatGPT**. Comprueba la conversación antes de enviar algo. Desactiva la depuración inalámbrica.

**Para llamar** necesitas macOS 14.2 o posterior, el botón de llamada en Chrome, BlackHole 2ch y SwitchAudioSource. Revisa `python3 setup.py doctor --goal calls`. Durante la llamada, el puente puede cambiar temporalmente la entrada predeterminada de la Mac a BlackHole. Termina otras grabaciones antes. Si estás de acuerdo, usa `python3 setup.py mac --calls`. Si ya tenías el puente, cuelga y pulsa **Pausar el puente** antes de actualizar. Recarga la extensión y vuelve a elegir el chat.

El botón verde inicia una llamada real. Ajusta el volumen desde el reloj. Al colgar, revisa que vuelva tu micrófono habitual. Si algo se interrumpió, pausa el puente y ejecuta `python3 setup.py recover-mic`. Puedes elegir la entrada en **Configuración del Sistema → Sonido**.

Para cambiar de dot o revocar un reloj perdido, pausa el puente, desvincula la Mac en el reloj si lo tienes y ejecuta `python3 setup.py mac --reset`. Añade `--calls` si quieres mantener las llamadas. Recarga la extensión, elige el chat y repite la vinculación.
