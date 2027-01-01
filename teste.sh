#!/bin/bash
# Uso: teste.sh <apk>. Cada caso diz se a tela principal voltou, em quanto tempo e se sobrou janela de erro do sistema.
P=br.prova
adb install -r -t "$1" >/dev/null
pid(){ adb shell pidof $P | tr -d '\r'; }
gpid(){ adb shell "ps -A -o PID,NAME" | tr -d '\r' | awk '$2=="br.prova:guard"{print $1}'; }
top(){ adb shell dumpsys activity activities | tr -d '\r' | grep -m1 -E 'topResumedActivity|mResumedActivity|ResumedActivity' | sed 's/^ *//'; }
err(){ adb shell dumpsys window windows | tr -d '\r' | grep -oE 'Window\{[^}]*(Application Error|Application Not Responding)[^}]*\}' | sort -u; }
abre(){ adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 4; }
limpa(){ adb shell am force-stop $P; adb shell input keyevent KEYCODE_HOME; sleep 2; adb logcat -c; }
fim(){ sleep "${2:-7}"; echo "== $1"; adb logcat -d -v time -s PROVA:I ActivityManager:I ActivityTaskManager:I | tr -d '\r' | grep -E 'PROVA|crash|Crash|bad|Background activity' | cut -c7-190; echo "-- pid=$(pid) topo=$(top) erro=[$(err)]"; }
segv(){ adb shell run-as $P kill -11 "$(pid)"; }
echo "##### API $(adb shell getprop ro.build.version.sdk)"
limpa; abre; echo "memória do vigia (KB PSS): $(adb shell dumpsys meminfo $(gpid) | grep -m1 TOTAL | tr -s ' ')"; fim "1 abrir" 1
adb logcat -c; adb shell am start -n $P/.Main --es c java >/dev/null 2>&1; fim "2 exceção, tratador do sistema"
limpa; abre; adb logcat -c; adb shell am start -n $P/.Main --es c quiet >/dev/null 2>&1; fim "3 exceção, tratador que mata calado"
limpa; abre; adb logcat -c; segv; fim "4 falha nativa"
adb logcat -c; segv; fim "5 nativa de novo (<60 s)"
adb logcat -c; segv; fim "6 nativa 3a vez"
limpa; abre; adb shell input keyevent KEYCODE_HOME; sleep 2; abre; adb logcat -c; segv; fim "7 nativa depois de ir à tela inicial e voltar"
limpa; abre; adb shell run-as $P kill -9 "$(gpid)"; sleep 1; adb logcat -c; segv; fim "8 vigia morto pelo sistema, depois nativa"
limpa; abre; adb shell input keyevent KEYCODE_HOME; sleep 3; adb logcat -c; segv; fim "9 nativa em segundo plano (não pode abrir)"
adb logcat -c; abre; fim "10 reabrir pelo ícone depois do 9" 1
limpa; abre; A=$(pid); adb shell input keyevent KEYCODE_HOME; sleep 2; abre; fim "11 ida e volta: pid antes $A" 1
limpa; abre; adb shell input keyevent KEYCODE_BACK; fim "12 voltar fecha tudo" 3
exit 0
