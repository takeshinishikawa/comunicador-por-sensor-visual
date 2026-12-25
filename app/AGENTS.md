# `:app`

**Tipo:** app Android (entra só com SDK) · **Pacote:** `io.github.takeshinishikawa.comunicador` (é também o `applicationId`)

## Responsabilidade
O app de verdade: junta os módulos, abre a `MainActivity` e tem o manifesto. Hoje a `MainActivity` mostra só o aviso e a versão;
a ligação dos contratos às implementações é o próximo passo (DI manual, só aqui).

## Regras
- Só ligação: regra que dá para testar na JVM mora no módulo dela.
- Permissões: as quatro de `scripts/permissions-allowlist.txt`, nunca `INTERNET`. Mudar a lista é decisão do dono.
- Cópia de segurança e transferência entre aparelhos desligadas: arquivo ou preferência nova continua coberta pelas duas listas em `res/xml`.
- O ONNX Runtime que vem com `:voice` fica fora do APK (`packaging` no build e conferência na CI) até a voz embutida entrar.
- `versionName` = `0.1.<execução da CI>-<commit>`, mostrado na tela para conferir o APK instalado.

## Como testar
`./gradlew :app:testDebugUnitTest` (Robolectric; precisa do SDK, a CI roda). `MainActivityTest` abre a Activity real
(`runAndroidComposeUiTest<MainActivity>`); `ManifestTest` confere permissões e backup no manifesto mesclado.
