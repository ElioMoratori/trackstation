#!/usr/bin/env bash
# Leva o áudio do TrackStation (tablet via USB) para um microfone virtual "TrackStation-USB"
# que aparece no OBS (e em qualquer app) como dispositivo de entrada.
# O tablet continua tocando no fone (Bluetooth ou P2) para você monitorar.
#
# Requisitos no PC: scrcpy >= 2.0, PipeWire. No tablet: Android 13+, depuração USB ativa.
# Uso: ./trackstation-obs.sh      (Ctrl+C para encerrar)

set -euo pipefail

SINK=soundpad_sink
SOURCE=soundpad_usb
# node.name continua "soundpad_*" (nome interno) para não quebrar fontes já configuradas no OBS.
BUFFER_MS=${BUFFER_MS:-50}   # latência; aumente (ex.: 100) se o áudio picotar

command -v scrcpy >/dev/null || { echo "scrcpy não encontrado."; exit 1; }
command -v pw-loopback >/dev/null || { echo "PipeWire (pw-loopback) não encontrado."; exit 1; }

ADB=${ADB:-$(command -v adb || echo "$HOME/android-dev/sdk/platform-tools/adb")}
if ! "$ADB" get-state >/dev/null 2>&1; then
    echo "Nenhum tablet conectado por USB (ative a depuração USB e autorize o PC)."
    exit 1
fi

# Dispositivo virtual: o que tocar em "TrackStation (saída)" sai em "TrackStation-USB" (entrada).
pw-loopback \
    --capture-props="media.class=Audio/Sink node.name=$SINK node.description=TrackStation-saida audio.position=[FL,FR]" \
    --playback-props="media.class=Audio/Source node.name=$SOURCE node.description=TrackStation-USB audio.position=[FL,FR]" &
LOOP_PID=$!
trap 'kill $LOOP_PID 2>/dev/null' EXIT
sleep 1

echo "Microfone virtual \"TrackStation-USB\" criado."
echo "No OBS: Fontes > + > Captura de entrada de áudio > dispositivo \"TrackStation-USB\"."
echo "Abra o TrackStation no tablet. Ctrl+C para encerrar."

"$ADB" shell am start -n com.elio.soundpad/.MainActivity >/dev/null 2>&1 || true

# --audio-source=playback --audio-dup: captura só o áudio dos apps e continua tocando no tablet.
scrcpy \
    --no-video --no-control --no-window \
    --audio-source=playback --audio-dup \
    --audio-codec=opus --audio-buffer="$BUFFER_MS" &
SCRCPY_PID=$!
trap 'kill $SCRCPY_PID $LOOP_PID 2>/dev/null' EXIT INT TERM

# Liga a saída do scrcpy ao dispositivo virtual (e tira do alto-falante do PC).
for _ in $(seq 1 40); do
    pw-link -o | grep -q '^scrcpy:output_FL' && break
    sleep 0.25
done
for ch in FL FR; do
    pw-link -l | awk -v p="scrcpy:output_$ch" '$0==p{f=1;next} /^[^ ]/{f=0} f && /\|->/{print $2}' |
        while read -r dest; do pw-link -d "scrcpy:output_$ch" "$dest" 2>/dev/null || true; done
    pw-link "scrcpy:output_$ch" "$SINK:playback_$ch"
done
echo "Áudio do tablet ligado ao \"TrackStation-USB\"."
wait $SCRCPY_PID
