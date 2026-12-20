# SoundPad — pad virtual de efeitos sonoros (Android)

App Android (Kotlin + Jetpack Compose, Android 7.0+).

## Uso
- **Barra lateral (☰)**: ★ Favoritos, CONJUNTOS (+ cria) e PASTAS (+ adiciona uma pasta de sons).
  Toque longo numa aba para renomear/excluir (conjuntos) ou recarregar/remover (pastas).
- **Grade 4×4**: até 16 pads por página; deslize para o lado se houver mais.
- **Toque no pad** sempre dispara o som do início. Vários pads tocam juntos.
- **Controles do pad**: VOL (volume individual), ❚❚/▶ pausa, ■ para, ↻ repetição, ☆/★ favorito,
  ⋯ cor e conjuntos.
- **Topo**: VOL geral e ■ PARAR TUDO. Volume final = geral × volume do pad.

## Áudio no OBS via USB (Linux + PipeWire)
O Android não se apresenta sozinho como placa de som USB, então o script
`tools/soundpad-obs.sh` usa o **scrcpy** (≥ 2.0) para trazer o áudio do tablet pelo cabo
e cria um microfone virtual **SoundPad-USB** no PC.

1. Tablet com Android 13+, depuração USB ativa e conectado ao PC.
2. Rode `tools/soundpad-obs.sh` (Ctrl+C encerra).
3. No OBS: Fontes → + → **Captura de entrada de áudio** → dispositivo **SoundPad-USB**.

O tablet continua tocando localmente (`--audio-dup`), então dá para monitorar num fone
Bluetooth ou P2 ligado nele. Se o áudio picotar: `BUFFER_MS=100 tools/soundpad-obs.sh`.

## Compilar
- **Android Studio**: abra a pasta `soundpad` → Run.
- **Linha de comando** (JDK 17 e Android SDK):
  ```bash
  JAVA_HOME=~/android-dev/jdk ANDROID_HOME=~/android-dev/sdk ./gradlew assembleDebug
  ```
  APK em `app/build/outputs/apk/debug/app-debug.apk`.
