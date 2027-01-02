#!/usr/bin/env bash
# Prova que as regras de build reprovam: planta violações por init script do Gradle (-I) e um repositório Maven falso,
# tudo em pasta temporária (nada versionado muda), e exige a mensagem certa de cada uma, não só o código de saída.
# Uso: build-rules-test.sh [modulos|licencas]   (sem argumento: os dois). `licencas` precisa do Android SDK e de rede.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
fails=0

run() { out="$(cd "$ROOT" && ./gradlew --console=plain "$@" 2>&1)"; code=$?; }
expect() { # descrição, trecho exato da mensagem
  if [ "$code" -ne 0 ] && grep -qF -- "$2" <<<"$out"; then echo "ok - $1"; grep -m1 -F -- "$2" <<<"$out"
  else echo "FALHOU - $1 (código $code): faltou \"$2\""; fails=1; fi
}
reject() { # descrição, trecho que não pode aparecer entre os erros
  if ! grep -qF -- "  - " <<<"$out" || grep -qF -- "  - $2" <<<"$out"; then echo "FALHOU - $1"; fails=1; else echo "ok - $1"; fi
}
pass() { if [ "$code" -eq 0 ]; then echo "ok - $1"; else echo "FALHOU - $1 (código $code): $(tail -n 40 <<<"$out")"; fails=1; fi; }

test_modules() {
  run help
  pass "módulos como estão no repositório passam"

  mkdir -p "$TMP/novo"; echo > "$TMP/novo/build.gradle"
  cat > "$TMP/modulos.gradle" <<EOF
settingsEvaluated { s -> s.include(':novo'); s.project(':novo').projectDir = new File('$TMP/novo') }
beforeProject { p ->
  if (p.path == ':tools:replay' && gradle.ext['comunicador.hasAndroidSdk'])
    p.pluginManager.withPlugin('org.jetbrains.kotlin.multiplatform') { p.pluginManager.apply('com.android.kotlin.multiplatform.library') }
}
afterProject { p ->
  def lib = { conf, dep -> p.dependencies.add(conf, dep) }
  def mod = { conf, path -> p.dependencies.add(conf, p.dependencies.project(path: path)) }
  if (p.path == ':core') { mod('commonMainImplementation', ':gaze'); lib('commonMainImplementation', 'androidx.room:room-runtime:2.8.0') }
  if (p.path == ':gaze') {
    mod('commonMainImplementation', ':core:testing')
    mod('commonTestImplementation', ':tools:replay')
    lib('commonMainImplementation', 'androidx.camera:camera-core:1.7.0')
    lib('commonMainImplementation', 'com.microsoft.onnxruntime:onnxruntime-android:1.28.0')
    if (p.rootProject.findProject(':lab:f0')) mod('commonMainImplementation', ':lab:f0')
  }
  if (p.path in [':data', ':safety', ':communication'])
    mod('commonMainImplementation', p.rootProject.findProject(':vision') ? ':vision' : ':gaze')
  if (p.path == ':app') mod('releaseImplementation', ':lab:f0')
  if (p.path == ':ui:designsystem') mod('commonMainImplementation', ':interaction')
  if (p.path == ':ui:screens') mod('commonMainImplementation', ':data')
  if (p.path == ':vision') lib('androidMainApi', 'com.google.mediapipe:tasks-vision:0.10.35')
}
EOF
  run -I "$TMP/modulos.gradle" help
  expect "ciclo (:gaze já usa :core)" ":core: 'commonMainImplementation' depende de :gaze: fora da lista permitida (permitidos: nenhum)"
  local tracker=":gaze"; grep -qF "Android SDK não encontrado" <<<"$out" || tracker=":vision"
  expect ":data com o rastreio" ":data: 'commonMainImplementation' depende de $tracker: fora da lista permitida (permitidos: :core)"
  expect ":safety com o rastreio" ":safety: 'commonMainImplementation' depende de $tracker: fora da lista permitida (permitidos: :core)"
  expect ":communication com o rastreio" ":communication: 'commonMainImplementation' depende de $tracker: fora da lista permitida (permitidos: :core)"
  expect "módulo novo sem linha na lista" ":novo: módulo sem linha na lista permitida"
  expect ":core:testing em configuração que não é de teste" ":gaze: 'commonMainImplementation' depende de :core:testing: fixtures de teste só em"
  expect "dependência de :tools:*" ":gaze: 'commonTestImplementation' depende de :tools:replay: ferramentas (:tools:*) ficam fora"
  expect "CameraX fora de :vision" ":gaze: 'commonMainImplementation' depende de androidx.camera:camera-core: só :vision pode usar"
  expect "ONNX Runtime fora de :voice" ":gaze: 'commonMainImplementation' depende de com.microsoft.onnxruntime:onnxruntime-android: só :voice pode usar"
  expect "Room fora de :data" ":core: 'commonMainImplementation' depende de androidx.room:room-runtime: só :data pode usar"
  reject ":core:testing em configuração de teste continua permitido" ":gaze: 'commonTestImplementation' depende de :core:testing"
  if grep -qF "Android SDK não encontrado" <<<"$out"; then
    echo "pulado (sem Android SDK) - :lab:*, :ui:*, MediaPipe como api e plugin Android em :tools:*"; return
  fi
  expect "dependência de :lab:*" ":gaze: 'commonMainImplementation' depende de :lab:f0: nenhum módulo pode depender de :lab:*"
  expect ":app com o laboratório só no release" ":app: 'releaseImplementation' depende de :lab:f0: nenhum módulo pode depender de :lab:*"
  expect ":ui:designsystem além de :core" ":ui:designsystem: 'commonMainImplementation' depende de :interaction: fora da lista permitida (permitidos: :core)"
  expect ":ui:screens além de :core e :ui:designsystem" ":ui:screens: 'commonMainImplementation' depende de :data: fora da lista permitida (permitidos: :core, :ui:designsystem)"
  expect "MediaPipe como api" ":vision: 'androidMainApi' depende de com.google.mediapipe:tasks-vision: com.google.mediapipe não pode ser 'api'"
  expect "plugin Android em :tools:*" ":tools:replay: ferramentas (:tools:*) não podem aplicar o plugin Android 'com.android.kotlin.multiplatform.library'"
}

# O que entra DEPOIS da conferência geral (fim da configuração) também reprova: um caso por execução, porque o primeiro
# já interrompe o build.
test_late_violations() {
  mkdir -p "$TMP/plugin/META-INF/gradle-plugins"
  echo "implementation-class=Falso" > "$TMP/plugin/META-INF/gradle-plugins/com.android.kotlin.multiplatform.library.properties"
  cat > "$TMP/tarde.gradle" <<EOF
import org.codehaus.groovy.control.*
def caso = System.getProperty('caso')
if (caso == 'plugin') { // plugin falso com id do Android: não precisa do SDK
  def config = new CompilerConfiguration(targetDirectory: new File('$TMP/plugin'))
  def unit = new CompilationUnit(config, null, new GroovyClassLoader(getClass().classLoader, config))
  unit.addSource('Falso', 'class Falso implements org.gradle.api.Plugin<Object> { void apply(Object target) {} }')
  unit.compile()
  beforeProject { p -> if (p.path == ':tools:replay') p.buildscript.dependencies.add('classpath', p.files('$TMP/plugin')) }
}
afterProject { p ->
  def testing = { p.dependencies.project(path: ':core:testing') }
  if (p.path == ':gaze') {
    if (caso == 'withDependencies') p.configurations.commonMainImplementation.withDependencies { it.add(testing()) }
    if (caso == 'defaultDependencies') p.configurations.jvmMainRuntimeOnly.defaultDependencies { it.add(testing()) }
    if (caso == 'projectsEvaluated') gradle.projectsEvaluated { p.dependencies.add('commonMainImplementation', testing()) }
    if (caso == 'biblioteca') p.configurations.commonMainImplementation.withDependencies { it.add(p.dependencies.create('androidx.room:room-runtime:2.8.0')) }
  }
  if (p.path == ':tools:replay' && caso == 'plugin') gradle.projectsEvaluated { p.pluginManager.apply('com.android.kotlin.multiplatform.library') }
}
EOF
  late() { run -I "$TMP/tarde.gradle" "-Dcaso=$1" :gaze:dependencies --configuration jvmRuntimeClasspath; }
  late nenhum
  pass "classpath de :gaze sem violação tardia resolve"
  late withDependencies
  expect ":core:testing posto por withDependencies" ":gaze: 'commonMainImplementation' depende de :core:testing: fixtures de teste só em"
  late defaultDependencies
  expect ":core:testing posto por defaultDependencies" ":gaze: 'jvmMainRuntimeOnly' depende de :core:testing: fixtures de teste só em"
  late projectsEvaluated
  expect ":core:testing posto em projectsEvaluated" ":gaze: 'commonMainImplementation' depende de :core:testing: fixtures de teste só em"
  late biblioteca
  expect "biblioteca de outro módulo posta por withDependencies" ":gaze: 'commonMainImplementation' depende de androidx.room:room-runtime: só :data pode usar"
  if grep -qF "Android SDK não encontrado" <<<"$out"; then # com SDK, o id acharia o plugin de verdade, não o falso
    late plugin
    expect "plugin Android em :tools:* aplicado em projectsEvaluated" ":tools:replay: ferramentas (:tools:*) não podem aplicar o plugin Android 'com.android.kotlin.multiplatform.library'"
  fi
}

pom() { # artefato, miolo do POM (grupo teste, versão 1.0)
  mkdir -p "$TMP/repo/teste/$1/1.0"
  echo "<project><modelVersion>4.0.0</modelVersion><groupId>teste</groupId><artifactId>$1</artifactId><version>1.0</version>$2</project>" \
    > "$TMP/repo/teste/$1/1.0/$1-1.0.pom"
}
lic() { printf '<license><name>%s</name><url>%s</url></license>' "$1" "${2:-}"; } # nome, URL (opcional)

test_licenses() {
  local apache="<licenses>$(lic 'The Apache Software License, Version 2.0')</licenses>"
  local parent='<parent><groupId>teste</groupId><artifactId>%s</artifactId><version>1.0</version></parent>'
  pom sem-licenca ""
  pom lgpl "<licenses>$(lic 'LGPL-2.1')</licenses>"
  pom nao-comercial "<licenses>$(lic 'CC BY-NC 4.0 (non-commercial)')</licenses>"
  pom desconhecida "<licenses>$(lic 'Licença da Casa')</licenses>"
  pom eigen "<licenses>$(lic 'MPL-2.0')</licenses>"
  pom gpl-excecao "<licenses>$(lic 'GNU General Public License, version 2, with the Classpath Exception')</licenses>"
  pom pai-gpl "<packaging>pom</packaging><licenses>$(lic 'GPL-3.0')</licenses>"
  pom filho-de-gpl "$(printf "$parent" pai-gpl)"
  pom pai-apache "<packaging>pom</packaging>$apache"
  pom limpa-pelo-pai "$(printf "$parent" pai-apache)"
  pom limpa-dupla "<licenses>$(lic 'GPL-2.0')$(lic 'The Apache Software License, Version 2.0')</licenses>"
  pom url-gpl "<licenses>$(lic 'The Apache Software License, Version 2.0' 'https://www.gnu.org/licenses/gpl-3.0.txt')</licenses>"
  pom gpl-so-debug "<licenses>$(lic 'GPL-3.0')</licenses>"
  pom piper-phonemize "$apache"
  pom limpa-direta "$apache<dependencies><dependency><groupId>teste</groupId><artifactId>transitiva-agpl</artifactId><version>1.0</version></dependency></dependencies>"
  pom transitiva-agpl "<licenses>$(lic 'AGPL-3.0')</licenses>"
  cat > "$TMP/licencas.gradle" <<EOF
settingsEvaluated { s -> s.dependencyResolutionManagement.repositories {
  maven { url = new File('$TMP/repo').toURI(); content { includeGroup('teste') } } } }
afterProject { p -> if (p.path == ':lab:f0') {
  ['sem-licenca', 'lgpl', 'nao-comercial', 'desconhecida', 'eigen', 'gpl-excecao', 'filho-de-gpl', 'limpa-pelo-pai', 'limpa-dupla',
   'url-gpl', 'nao-existe', 'piper-phonemize', 'limpa-direta'].each { p.dependencies.add('implementation', "teste:\$it:1.0") }
  p.dependencies.add('releaseImplementation', 'com.itextpdf:itextpdf:5.5.13.4') // AGPL de verdade, só no release
  p.dependencies.add('debugImplementation', 'teste:gpl-so-debug:1.0')
} else if (p.path == ':core') { p.dependencies.add('commonMainImplementation', p.files('$TMP/avulsa.aar'))
} else if (p.path == ':vision') { // sem as exclusões de vision/build.gradle.kts, a telemetria volta por aqui
  p.dependencies.add('androidMainImplementation', 'com.google.mediapipe:tasks-core:0.10.35') } }
EOF
  run --no-configuration-cache -I "$TMP/licencas.gradle" :lab:f0:checkLicenses
  expect "AGPL real (itextpdf), só no release" "com.itextpdf:itextpdf:5.5.13.4: licença proibida: "
  expect "GPL só no debug" "teste:gpl-so-debug:1.0: licença proibida: GPL-3.0"
  expect "dependência não resolvida" "teste:nao-existe:1.0: não resolvida em "
  expect "nome permitido com URL de licença proibida" "teste:url-gpl:1.0: licença proibida: The Apache Software License, Version 2.0 https://www.gnu.org/licenses/gpl-3.0.txt"
  expect "POM sem licença" "teste:sem-licenca:1.0: licença ausente: nenhuma licença no POM nem nos POMs pai"
  expect "LGPL" "teste:lgpl:1.0: licença proibida: LGPL-2.1"
  expect "não comercial" "teste:nao-comercial:1.0: licença proibida: CC BY-NC 4.0"
  expect "licença fora da lista" "teste:desconhecida:1.0: licença fora da lista permitida: Licença da Casa"
  expect "MPL-2.0 em dependência Maven, mesmo com o nome de uma exceção" "teste:eigen:1.0: licença fora da lista permitida: MPL-2.0"
  expect "GPL com exceção, sozinha" "teste:gpl-excecao:1.0: licença proibida: GNU General Public License"
  expect "GPL herdada do POM pai" "teste:filho-de-gpl:1.0: licença proibida: GPL-3.0 (do POM pai teste:pai-gpl:1.0)"
  expect "nome proibido com POM Apache" "teste:piper-phonemize:1.0: componente proibido pelo nome"
  expect "telemetria que volta pelo MediaPipe" "com.google.android.datatransport:transport-runtime:3.1.0: componente proibido pelo nome"
  expect "firebase que volta pelo MediaPipe" "com.google.firebase:firebase-encoders:17.0.0: componente proibido pelo nome"
  expect "arquivo local sem POM" ":core: 'commonMainImplementation' usa arquivo local, sem POM para ler a licença: [avulsa.aar]"
  expect "AGPL transitiva, com o caminho" "teste:transitiva-agpl:1.0: licença proibida: AGPL-3.0. Puxada por: :lab:f0 → teste:limpa-direta:1.0 →"
  reject "licença permitida herdada do POM pai passa" "teste:limpa-pelo-pai"
  reject "licença dupla com uma opção permitida passa" "teste:limpa-dupla"

  # A tela de créditos do :app contra as dependências de verdade: a lista do repositório passou em scripts/check-licenses; esta
  # cópia tem uma violação de cada.
  local credits="$TMP/componentes.txt"
  sed -e '/^JSpecify /d' -e '/^FFT de Takuya Ooura /d' -e '/^Okio /s/Apache-2.0/MIT/' -e '/^ruy /s/Apache-2.0/MPL-2.0/' \
    -e '/^Eigen /s/MPL-2.0/EPL-2.0/' -e '/^cpuinfo /s/dentro:.*/maven:com.google.guava:guava/' \
    -e '/^Darts-clone /s/dentro:.*/dentro:androidx.camera:camera-core:1.7.0/' -e '/^pthreadpool /s/$/ so:libx.so/' \
    -e '/^MediaPipe |/s/tasks-vision:0.10.35/tasks-vision:0.10.34/' "$ROOT/app/src/main/assets/creditos/componentes.txt" > "$credits"
  echo "Fantasma | MIT | MIT-comunicador.txt | ninguém | nada | maven:teste.fantasma" >> "$credits"
  echo "Coisa nossa | GPL-3.0 | MIT-comunicador.txt | ninguém | nada | projeto" >> "$credits"
  run --no-configuration-cache "-Pcreditos=$credits" :app:checkLicenses
  expect "dependência do app sem crédito" "org.jspecify:jspecify:1.0.0: sem linha nos créditos (componentes.txt)"
  expect "crédito com outra licença" "com.squareup.okio:okio:3.17.0: nos créditos (com.squareup.okio) a licença é MIT, e no POM é Apache-2.0"
  expect "crédito de componente que saiu" "créditos, Fantasma: 'teste.fantasma' não casa com nenhuma dependência"
  expect "versão nova do MediaPipe pede novo inventário" "com.google.mediapipe:tasks-vision:0.10.35: sem linha nos créditos"
  local denied="licença fora da lista permitida e sem exceção do dono"
  expect "outra biblioteca com uma licença aceita só para a Eigen" "créditos, ruy: $denied: MPL-2.0"
  expect "biblioteca da exceção com outra licença" "créditos, Eigen: $denied: EPL-2.0"
  expect "biblioteca da exceção como dependência Maven" "créditos, cpuinfo: $denied: BSD-2-Clause (maven:com.google.guava:guava)"
  expect "dependência Maven com a licença da exceção" "com.google.guava:guava:33.3.1-android: nos créditos (com.google.guava:guava) a licença é BSD-2-Clause"
  expect "biblioteca da exceção dentro de outra dependência" "créditos, Darts-clone: $denied: BSD-2-Clause (dentro:androidx.camera:camera-core:1.7.0)"
  expect "biblioteca da exceção que também é um .so do APK" "créditos, pthreadpool: $denied: BSD-2-Clause"
  expect "linha do projeto com licença que não é nossa" "créditos, Coisa nossa: $denied: GPL-3.0 (projeto)"
  expect "exceção do dono que sumiu dos créditos" "exceção do dono sem linha nos créditos: FFT de Takuya Ooura | LicenseRef-Ooura | com.google.mediapipe:tasks-core"
  reject "linha do projeto com CC0-1.0 passa" "créditos, Common Voice"
  reject "exceção do dono, como está escrita, passa" "créditos, Boost"
  reject "grupo cobre o subgrupo, e o trecho mais longo ganha" "androidx.datastore:datastore-preferences-external-protobuf"

  mkdir -p "$TMP/apk/lib/arm64-v8a"; touch "$TMP/apk/classes.dex" "$TMP/apk/lib/arm64-v8a/libonnxruntime.so"
  (cd "$TMP/apk" && zip -qr ../limpo.apk . && touch lib/arm64-v8a/libespeak-ng.so && zip -qr ../sujo.apk .)
  out="$("$ROOT/scripts/check-licenses" --apk "$TMP/sujo.apk" 2>&1)"; code=$?
  expect "espeak-ng dentro do APK" "sujo.apk contém lib/arm64-v8a/libespeak-ng.so: componente proibido"
  out="$("$ROOT/scripts/check-licenses" --apk "$TMP/limpo.apk" 2>&1)"; code=$?
  pass "APK sem nome proibido passa"

  echo "Motor | MIT | x.txt | alguém | nada | maven:a.b so:libonnxruntime.so arquivo:classes.dex" > "$credits"
  credits() { out="$("$ROOT/scripts/check-licenses" --creditos "$1" "$credits" 2>&1)"; code=$?; }
  credits "$TMP/limpo.apk"
  pass "APK com todo .so nos créditos passa"
  credits "$TMP/sujo.apk"
  expect ".so sem crédito" "sujo.apk contém libespeak-ng.so, sem linha nos créditos"
  sed -i 's/classes.dex/assets\/modelo.task so:libsumiu.so/' "$credits"
  credits "$TMP/limpo.apk"
  expect "crédito de .so que não está no APK" "os créditos citam libsumiu.so, que não está em limpo.apk"
  expect "crédito de arquivo que não está no APK" "os créditos citam assets/modelo.task, que não está em limpo.apk"

  # O modo completo, que é o que a CI usa: script real numa raiz temporária, com um gradlew falso que só imita o resultado.
  local root="$TMP/raiz" apks="$TMP/raiz/lab/f0/build/outputs/apk/debug"
  mkdir -p "$root/scripts" "$apks"
  cp "$ROOT/scripts/check-licenses" "$ROOT/scripts/forbidden-components.txt" "$root/scripts/"
  cat > "$root/gradlew" <<'EOF'
#!/usr/bin/env bash
case " $* " in *" checkLicenses "*) echo "checkLicenses falso saiu com $GRADLEW_FALSO"; exit "$GRADLEW_FALSO" ;; esac
EOF
  chmod +x "$root/gradlew"
  full() { out="$(GRADLEW_FALSO="$1" "$root/scripts/check-licenses" 2>&1)"; code=$?; }
  full 0
  expect "modo completo sem APK gerado" "nenhum APK encontrado"
  cp "$TMP/limpo.apk" "$apks/b-limpo.apk"
  full 0
  pass "modo completo com licenças e APK limpos passa"
  full 1
  expect "modo completo com licença reprovada e APK limpo" "checkLicenses falso saiu com 1"
  local app="$root/app/build/outputs/apk/debug"
  mkdir -p "$app" "$root/app/src/main/assets/creditos"
  cp "$TMP/limpo.apk" "$app/app.apk"
  echo "Motor | MIT | x.txt | alguém | nada | maven:a.b" > "$root/app/src/main/assets/creditos/componentes.txt"
  full 0
  expect "modo completo com .so do app sem crédito" "app.apk contém libonnxruntime.so, sem linha nos créditos"
  rm -r "$app"
  cp "$TMP/sujo.apk" "$apks/a-sujo.apk"
  full 0
  expect "modo completo com licenças limpas e um APK sujo antes de um limpo" "a-sujo.apk contém lib/arm64-v8a/libespeak-ng.so"
}

case "${1:-}" in
  modulos) test_modules; test_late_violations ;;
  licencas) test_licenses ;;
  "") test_modules; test_late_violations; test_licenses ;;
  *) echo "argumento desconhecido: $1" >&2; exit 2 ;;
esac
exit "$fails"
