# `:safety`

**Tipo:** KMP (alvos `jvm()` e Android — este só com SDK, ver AGENTS.md da raiz §5) · **Pacote:** `io.github.takeshinishikawa.comunicador.safety`

## Responsabilidade
Campainha: `BellPort` e a retomada da chamada depois de reabrir o app (`BellSessionStore`).
Avisos do aparelho: bateria, carregador, calor, campainha e voz sem som. Reabrir depois de uma falha.

## API pública
- `BellController` (`BellPort`, comum): toca 10 s a cada 30 s até `silence()` ou o teto; `resume()` retoma, uma vez por
  abertura e depois de ler os ajustes, a chamada que uma queda interrompeu. `ring()` entre repetições soa já, com o mesmo
  início e teto. Os comandos entram numa fila: `state` muda logo
  depois, não dentro de `ring()`.
  `test()`: o mesmo som por 3 s, sem ser chamada (`testing`, nunca `state`; nada gravado nem notificado); `ring()` no meio vira chamada na hora.
- `BellTestRules` (comum): o que a faixa do teste diz (`BellTestStep`), do convite à resposta; o prazo do convite só anda com ele à vista.
- `androidBell(context, scope, store, capMinutes)` (Android): monta o `BellController` com som de alarme e `BellService`.
  Uma vez por processo, com o escopo do app.
- `AttentionSound().play()` (Android): som curto, no volume da voz, das frases com `alertCaregiver`; `onAlarm = true` o toca no canal de alarme. Não é a campainha.
- `DeviceAlertRules` (comum): `DeviceReading` + tempo → o que mostrar (`shown`) e o que falar (`toSay`/`said`/`cut`). Uma fala por ocorrência,
  nunca a mesma em menos de 5 min; cortada, tenta de novo após 20 s, no máximo 3 vezes ao todo. Causa que some e volta
  só recomeça o aviso (topo e fechado) 5 min depois do começo anterior, e oscilar não empurra esse prazo; o ciclo inteiro está no KDoc. `unwatched()` ao voltar à frente: cabo tirado em segundo plano não é avisado. Campainha sem som (alarme) é só visual; voz sem som (mídia), visual e um som curto pelo alarme; as duas juntas, uma faixa só. Sem voz em português (`DeviceReading.voice`, que `:app` preenche), entre as duas: o mesmo ciclo e o mesmo som, sem volume que conserte. Os textos estão em `AlertKind`.
- `FailureHistory` (comum) e `openFailureHistory(context)` (Android): a marca "na tela", num arquivo próprio e gravada na hora. Quem abre e a encontra
  conta uma falha (`reopened`; 3 em 5 min = `isRepeating`, até `forgive()`), seja qual for a causa; `onScreen(false)` a apaga. Criar já marca: uma por processo, antes das outras peças.
- `ReopenBrake` (comum) e `openReopenBrake(context)` (Android): a conta da tela-vigia, num arquivo só do processo dela; nega na 6ª reabertura em 5 min, até `release()`.
- `AndroidDevice` (`DevicePort`, Android): a leitura, `raiseMutedVolumes()` (só o canal que está sem som) e `raiseBellVolume()` (a campainha, até o máximo em dois toques), sem permissão nenhuma. Campo que falha vem `null`. `thermalStatus` é só para mostrar; quem avisa é `overheated`.

## Regras
- **O som é do processo, não do serviço.** `BellService` só mantém o processo vivo e mostra a notificação com "Silenciar";
  recusado pelo Android, a campainha toca do mesmo jeito e a próxima repetição tenta abri-lo de novo.
- Entre repetições a faixa toca com volume zero, de propósito: sem isso, com a tela apagada, o aparelho poderia dormir.
- Sons gerados em `Tones` (nenhum arquivo de terceiros).
- Depende só de `:core`; nunca de `:vision` (build falha).
- A máquina de estados fica em `commonMain`, com `Clock` injetado; em `androidMain`, só o serviço e o som.
- Nada aqui lança para a tela: a campainha tem de funcionar com câmera, voz e disco falhando.

## Como testar
`./gradlew :safety:jvmTest` (sem SDK); `:safety:allTests` roda também no alvo Android. O serviço é testado
em `androidHostTest` (Robolectric), que só roda na CI; o som de verdade, só no aparelho. Fakes em `:core:testing`.
