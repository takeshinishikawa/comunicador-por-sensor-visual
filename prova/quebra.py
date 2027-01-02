"""Quebra o código de propósito: quebra.py <n>. Falha se o trecho não existir uma única vez."""
import sys,glob
S="ui/screens/src/commonMain/kotlin/io/github/takeshinishikawa/comunicador/ui/screens/"; D="ui/designsystem/src/commonMain/kotlin/io/github/takeshinishikawa/comunicador/ui/designsystem/"
Q={
"1-so-campainha":(S+"ComunicadorScreen.kt","LocalQuiet provides (state.speaking != null || state.bell.isActive)","LocalQuiet provides (state.bell.isActive)"),
"2-so-fala":(S+"ComunicadorScreen.kt","LocalQuiet provides (state.speaking != null || state.bell.isActive)","LocalQuiet provides (state.speaking != null)"),
"3-religa-tudo":(D+"ReadAloud.kt","if (quiet) muted = true else if (text != heard) muted = false","muted = quiet"),
"4-nunca-religa":(D+"ReadAloud.kt","else if (text != heard) muted = false",""),
"5-aviso-fixo":(S+"PhraseEditorScreen.kt","maxOf(WARNING_HEIGHT, highest)","WARNING_HEIGHT"),
"6-passo-2":(S+"PhraseEditorScreen.kt","maxSp = 18, stepSp = 1","maxSp = 18"),
"7-setas-ao-lado":(S+"PhraseEditorScreen.kt","val arrowsBelow = hasWords && hasArrows && LocalDensity.current.fontScale >= LARGE_FONT","val arrowsBelow = false"),
"8-ritmo-sem-nome":(S+"PaceScreen.kt",'modifier.semantics { paneTitle = "Ritmo" }.',"modifier."),
"9-seta-sem-rotulo":(S+"PhraseEditorScreen.kt",', description = "Subir ${item.label}"',""),
"10-faixa-direta":(D+"Bar.kt",".readAloud(line.text)",".semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }"),
}
f,a,b=Q[sys.argv[1]]; s=open(f,encoding="utf-8").read(); assert s.count(a)==1,(s.count(a),a)
s=s.replace(a,b)
if "liveRegion =" in b: s=s.replace("\nimport ","\nimport androidx.compose.ui.semantics.liveRegion\nimport ",1)
open(f,"w",encoding="utf-8").write(s); print("quebrado",sys.argv[1])
