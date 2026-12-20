# TrackStation — pad virtual de efeitos sonoros (Android)

App Android (Kotlin + Jetpack Compose, Android 7.0+).

## Uso
- **Barra lateral (☰)**: ★ Favoritos, CONJUNTOS (+ cria) e PASTAS (+ adiciona uma pasta de sons).
  Toque longo numa aba para renomear/excluir (conjuntos) ou recarregar/remover (pastas).
- **Grade 4×4**: até 16 pads por página; deslize para o lado se houver mais.
- **Toque no pad** sempre dispara o som do início. Vários pads tocam juntos.
- **Controles do pad**: VOL (volume individual), ❚❚/▶ pausa, ■ para, ↻ repetição, ☆/★ favorito,
  ⋯ cor e conjuntos.
- **Topo**: AUTO NÍVEL (iguala a intensidade das trilhas), MASTER em dB, medidor de saída
  (é o nível que chega no PC) e ■ PARAR TUDO. Toque no valor em dB para voltar a 0 dB.
- O volume é aplicado no próprio sinal, então o PC recebe o mesmo nível que o tablet toca.

## Áudio no OBS via USB (Linux + PipeWire)
O Android não se apresenta sozinho como placa de som USB, então o script
`tools/trackstation-obs.sh` usa o **scrcpy** (≥ 2.0) para trazer o áudio do tablet pelo cabo
e cria um microfone virtual **TrackStation-USB** no PC.

1. Tablet com Android 13+, depuração USB ativa e conectado ao PC.
2. Rode `tools/trackstation-obs.sh` (Ctrl+C encerra).
3. No OBS: Fontes → + → **Captura de entrada de áudio** → dispositivo **TrackStation-USB**.

O tablet continua tocando localmente (`--audio-dup`), então dá para monitorar num fone
Bluetooth ou P2 ligado nele. Se o áudio picotar: `BUFFER_MS=100 tools/trackstation-obs.sh`.

## Compilar
- **Android Studio**: abra a pasta do projeto → Run.
- **Linha de comando** (JDK 17 e Android SDK):
  ```bash
  JAVA_HOME=~/android-dev/jdk ANDROID_HOME=~/android-dev/sdk ./gradlew assembleDebug
  ```
  APK em `app/build/outputs/apk/debug/app-debug.apk`.
