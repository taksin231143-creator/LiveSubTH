mkdir -p out; exec > >(tee out/log.txt) 2>&1
adb root; sleep 3; adb wait-for-device; sleep 2; adb shell settings put global hide_error_dialogs 1; adb shell settings put global heads_up_notifications_enabled 0
adb shell wm size 1080x2340; adb shell wm density 450; sleep 3
adb shell pm disable-user --user 0 com.google.android.gms; sleep 20
adb install -r app/build/outputs/apk/debug/app-debug.apk; adb install -r mock/build/outputs/apk/debug/mock-debug.apk
adb shell pm grant com.bas.voicekey android.permission.RECORD_AUDIO
for i in $(seq 1 30); do adb shell ime list -a -s | grep -q voicekey && break; sleep 2; done
adb shell ime enable com.bas.voicekey/.VoiceKeyboard; adb shell ime set com.bas.voicekey/.VoiceKeyboard; sleep 3
adb shell settings put secure show_ime_with_hard_keyboard 1
st(){ adb logcat -d -s MOCKPC:I | grep PC= | tail -1 | sed 's/.*PC=/PC=/'; }
shot(){ adb exec-out screencap -p > out/$1.png; }
say(){ echo "--- say: $1"; adb shell "am broadcast -a com.bas.voicekey.TEST -p com.bas.voicekey --es say '$1'" >/dev/null; sleep ${2:-4}; st; }
mic(){ adb shell "am broadcast -a com.bas.voicekey.TEST -p com.bas.voicekey --ei mic 1" >/dev/null; sleep $1; }
mute(){ adb shell dumpsys audio | grep -A3 -- '- STREAM_MUSIC' | grep -i muted | head -1; }
vis(){ adb shell dumpsys input_method | grep -o 'mInputShown=[a-z]*' | head -1; }
fix(){ if ! vis | grep -q true; then echo "** TAP NEEDED"; adb shell input tap 400 2200; sleep 4; vis; fi; }
suite(){ echo "===== $1"; adb shell am force-stop com.google.chromeremotedesktop; sleep 2
adb logcat -c; adb shell am start -n com.google.chromeremotedesktop/com.mock.Main --es q "$1"; sleep 8
adb shell input tap 400 2200; sleep 4; vis; shot $1_0
mic 2; echo "mic on"; mute
for w in หนึ่ง สอง สาม สี่ ห้า; do say $w 5; fix; done; shot $1_1
say 'ลบ' 6; fix; say 'ลบ' 6; fix; say 'ลบ' 6; fix
say 'ครับ enter' 6; fix
say 'บรรทัดสอง'; fix
say 'ลบทั้งหมด' 9; fix
say 'enter'; fix
say 'ส่ง'; fix
adb shell 'for i in 1 2 3; do am broadcast -a com.bas.voicekey.TEST -p com.bas.voicekey --es say "รัว$i" >/dev/null; done'; sleep 14; echo burst; st; vis
echo "mic still on?"; mute; shot $1_2
adb shell input keyevent 4; sleep 4; echo hidden; mute; vis; }
suite keep
adb shell am force-stop com.bas.voicekey; adb shell pm clear com.bas.voicekey; adb shell pm grant com.bas.voicekey android.permission.RECORD_AUDIO; adb shell ime enable com.bas.voicekey/.VoiceKeyboard; adb shell ime set com.bas.voicekey/.VoiceKeyboard; sleep 3
suite refocus
adb shell pm clear com.bas.voicekey; adb shell pm grant com.bas.voicekey android.permission.RECORD_AUDIO; adb shell ime enable com.bas.voicekey/.VoiceKeyboard; adb shell ime set com.bas.voicekey/.VoiceKeyboard; sleep 3
suite syncfocus
adb shell am start -n com.bas.voicekey/.MainActivity; sleep 3; shot z_main
adb logcat -d -b crash | head -40
exit 0
