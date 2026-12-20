# SoundPad — pad virtual de efeitos sonoros (Android)

App Android (Kotlin + Jetpack Compose, Android 7.0+).

## Uso
1. Toque em **Pasta** e escolha a pasta com seus efeitos sonoros.
2. Cada arquivo de áudio (mp3, wav, ogg, m4a, aac, flac, opus…) vira um pad na mesa.
3. **Toque** no pad dispara o som; tocar de novo para. Vários sons podem tocar juntos.
4. **Toque longo** liga/desliga a repetição (loop) do pad 🔁.
5. **PARAR TUDO** silencia tudo; o controle 🔊 ajusta o volume geral.
6. O app lembra a última pasta escolhida; ⟳ recarrega se você adicionar arquivos.

## Compilar
- **Android Studio**: abra a pasta `soundpad` → Run.
- **Linha de comando** (precisa de JDK 17 e Android SDK com `ANDROID_HOME` definido):
  ```bash
  gradle wrapper && ./gradlew assembleDebug
  ```
  APK gerado em `app/build/outputs/apk/debug/app-debug.apk`.
