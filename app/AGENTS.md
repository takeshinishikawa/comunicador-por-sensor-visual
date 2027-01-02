# `:app`

**Tipo:** app Android (entra só com SDK) · **Pacote:** `io.github.takeshinishikawa.comunicador` (é também o `applicationId`)

## Responsabilidade
O app de verdade: junta os módulos, abre a `MainActivity` e tem o manifesto. DI manual, só aqui.

| Onde | O quê |
| :--- | :--- |
| `wiring/AppController` | liga quadros, toque, tempo, voz, campainha e disco à `TalkSession`; o olhar é lido pela `AppDirectionReading` de `:gaze` (só a íris, sem compensação de pose); dono da calibração da posição atual e do interruptor da correção do descanso (`setRestCorrection`: só em RAM, **desligada por padrão**, trocar zera a medição); dono da trava de posição (`PositionGuard`): `position` diz o que mostrar, e o centro refeito fica só em RAM |
| `wiring/TrackingController` | uma coleta da câmera só com o app à frente e permissão; estados e novas tentativas espaçadas |
| `wiring/VoiceDesk` | quem fala agora: a frase da pessoa ganha da orientação e da trava, e todas elas, do exemplo da voz (`sample`), falado nos Ajustes a cada mudança de velocidade ou tom, só com o canal livre. Orientação e aviso: tom normal e no máximo 1,6 × |
| `wiring/PlacementDesk` | a posição e a luz ao vivo (`PhonePlacement` de `:gaze`) quando falta calibrar ou a calibração falhou; só calcula, e só liga o sensor de luz (`LightPort`), enquanto uma tela coleta `AppController.placement`. Não fala, não grava, não impede |
| `wiring/DeviceAlerts` | lê o aparelho a cada 2 s, só com o app à frente e fora da thread principal; mostra e fala o que a `DeviceAlertRules` de `:safety` manda, só com o canal livre. Voz sem som ou ausente: em vez de falar, um som curto pelo canal de alarme, nunca com a campainha em curso. Quem precisa da voz corta o aviso, que sai inteiro depois (até 3 tentativas, 20 s entre elas) |
| `wiring/BellCheck` | o teste da campainha: o convite na faixa ao abrir o app (nunca depois de uma queda) e o botão dos Ajustes, pelo mesmo `press`. Cede a todo aviso e a todo estado do olhar que não seja "tudo bem" (`hasRoomForBellCheck`); com ele no ar, `voiceIsFree` é falso |
| `wiring/VoiceChain` | voz do sistema → texto e bipe; refaz o motor que morreu e mantém cada motor na thread dele. O motor padrão primeiro; outro instalado, só se ele não tem a voz, não iniciou em duas tentativas espaçadas ou perdeu duas falas seguidas. Publica `VoiceState`, que `DeviceAlerts` mostra na faixa e `Invites` e os Ajustes explicam: "falta" só com resposta de motor; "não respondeu" também para o que se diz pronto e não fala |
| `wiring/WordMemory` | dicionário (lido em `Dispatchers.Default`) e aprendizado do teclado; só grava depois de ler (se a leitura falhou, tenta de novo a cada fala), e esquecer ganha de uma leitura em curso |
| `wiring/DraftMemory` | o texto do teclado ainda não falado, no disco até ser falado ou apagado; o de 12 h ou mais, contadas da última letra, não volta, e só sai do disco na abertura seguinte. Uma leitura, depois uma gravação por vez, só do último. Falado ou vazio, sai do disco; o que a pessoa já escreveu ganha do que o disco trouxer |
| `wiring/PhraseCopy` | a cópia das frases e dos ajustes em arquivo: só salva depois de ler o disco, só diz "Salvo" depois de reler, e restaura em dois tempos (resumo, `confirm`), pela sessão. Do arquivo só vêm os ajustes que têm botão no app (das direções do olhar, só as de `AppSettings.OFFERED_MODES`). Frase mudada com o pedido em curso refaz a resposta (`phrasesChanged`). Todo pedido tem limite de tempo; quem serve o arquivo é outro app |
| `wiring/Diagnosis`, `wiring/DiagnosisDesk` | o relatório para quem cuida (HU-070): `Diagnosis`, só números, `Boolean` e `enum`, e as linhas que se veem e se copiam; lido a cada 1 s, com o sensor de luz ligado, só enquanto uma tela coleta `AppController.diagnosis` com o app à vista. `BellTally` conta chamadas, `StopTally`, paradas da câmera e da leitura do rosto, `CountingLog`, eventos por código. Tudo só em RAM |
| `wiring/RestartNotice` | a voz depois de uma falha, só com o canal livre: "O comunicador reiniciou." (até 3 tentativas) ou, no modo seguro, um chamado repetido até alguém tocar na tela, com o som pelo canal de alarme |
| `wiring/VisibleScreens` | app à frente = alguma Activity à frente, em qualquer ordem de `onStart`/`onStop` |
| `wiring/GazeMeter`, `wiring/Invites` | medição de teste (só agregados em RAM; conta nas frases, no sim ou não e na pausa, não no teclado; vertical a partir do centro calibrado e o que o app usou, igual com a correção do descanso desligada; abertura do olho e `eyeBlink` da calibração e no mais fechado visto, em médias de 1 s, nunca por quadro); convites da abertura (câmera, voz, calibrar; dispensar o da voz não fecha o de calibrar) e textos da medição |
| `AppGraph`, `ComunicadorApp` | as peças de verdade, uma vez por processo, montadas só pela `MainActivity`; exceção que ninguém tratou, com a tela à vista: `APP_CRASHED` e encerra calado |
| `GuardActivity` | o ícone do app: a tela-vigia, em processo próprio e embaixo da principal. O processo do app morreu à vista, por qualquer motivo, e o Android a mostra: ela reabre, com o `ReopenBrake` de `:safety` |
| `AndroidCopyFiles` | os arquivos da tela do Android (`CopyFiles`) e os dois pedidos, sem permissão: salvar só no próprio celular |
| `AndroidLight` | o sensor de luz (`TYPE_LIGHT`, sem permissão) atrás de `LightPort` |
| `AndroidCamera`, `AndroidVoice` | câmera (`:vision`) e voz do sistema (`:voice`) atrás de `CameraPort` e `VoiceOutput` |
| `Credits` | lê de `assets/creditos` a lista e os textos da tela de créditos |
| `MainActivity` | desenha o estado, pede a permissão, avisa quando está à frente, trata o Voltar (`ScreenPlace`); sozinha na tarefa (o Android encerrou a vigia junto), refaz a vigia embaixo, uma vez por processo, antes de tocar no `AppGraph`. Fixa e solta o app na tela |

## Regras
- **`wiring/` não usa `android.*`**: o caminho inteiro, da câmera à voz, roda em teste comum. O que é do Android fica fora dela, fino.
- **A `MainActivity` nunca se encerra** (`finish`), a não ser para refazer a vigia: ela, embaixo, abriria outra. O Voltar do Android manda para trás; nos Ajustes sobe um nível (aviso aberto, parte, primeira tela, frases), pois ali quem volta é quem cuida, e o comunicador não pode sumir da tela da pessoa.
- **Fixar o app na tela** só pelo toque em Ajustes, App e celular, nunca sozinho, nem depois de uma queda: o pedido de confirmação cobre a tela, e o olhar não o responde. Fixado, o Android
  recusa `CLEAR_TASK` e encerrar a única tela da tarefa: `GuardActivity.restore` põe a vigia na mesma tarefa. No Android 8 nem isso vale, e no 9 e no 10 não há prova: antes do 11 a principal segue sem vigia.
- **Modo seguro** (3 falhas à vista em 5 min, `FailureHistory` de `:safety`): o `TrackingController` não recebe a permissão, então a câmera nunca é aberta; `SAFE_MODE` ganha de todo outro estado.
  Sai pelo toque na faixa (`LeaveSafeMode`, que zera a conta) ou sozinho, só quando a tela é criada de novo com menos de 3 falhas nos últimos 5 min; voltar à frente não basta (o Voltar do Android só manda para trás).
- "Forçar erro" e "Forçar queda", no fim do Diagnóstico, só com `BuildConfig.DEBUG`.
- **Nada do app no processo `:guard`:** nem `graph`, nem câmera, voz do sistema ou o disco do app; só o arquivo `vigia`, do freio, que o processo principal não abre.
- **Arquivo da cópia:** só frases e ajustes, e só sai do celular se quem cuida o enviar. Nada dele, nem o erro que o outro app deu, vai a log.
- **Relatório do diagnóstico:** nada do olhar, da pálpebra, de frase ou do teclado; do rosto, só distância e ângulo. Campo novo em `Diagnosis` é decisão do dono, e um teste lista os que há.
  Vai para a área de transferência só no toque.
- **Frases editadas:** a sessão manda; o que o repositório publicar depois do primeiro toque é ignorado. No editor, o Voltar do Android anda um passo.
- **Toque e campainha não esperam nem dependem de câmera, voz ou disco.** Peça que falha vira estado; exceção solta vira
  `EventCode.APP_ERROR` e as outras seguem.
- **Todo quadro passa pela trava antes do estimador**, e travada nenhum chega à sessão: `OUT_OF_PLACE` zera a escolha e a campainha em andamento. O que muda
  de tela, voz, campainha ou calibração tem de chegar a ela (`updateGuard`, `use`, `publishCalibration`). `use` é calibração nova; `readWith`, só outra leitura dela. Sem câmera, a trava chama dizendo isso, e não que o celular saiu do lugar.
- **O pedido de olhar para o meio é só da trava**: `Cue(LOOK_AT_CENTER)` vira `doubtCenter`, e o estado é `CENTER_CHECK`. `use(fresh = true)` só para a que acabou de
  ser medida; as outras começam em dúvida. Segundo plano: `guard.unwatched()`, que guarda o centro refeito e o confere na volta.
  Em só toque a dúvida é muda, menos a que continua uma trava.
- **Calibração gravada passa pela regra da coleta** (`CalibrationGuide.isUsable`, lado fraco pela leitura do app; sem a posição do rosto não vale): só o lado de baixo
  fraco, vale com aviso por voz a cada abertura (cortado pela trava, repete inteiro quando o olhar volta); outro lado, é como não haver calibração.
- **Direções do olhar** (`AppSettings.directionMode`): `known` e o disco guardam a calibração como foi medida; quem usa passa por `fitted`, que a lê no modo (só vertical = sem o
  horizontal) ou diz que não serve, e aí é "falta calibrar". Mudou o modo por qualquer caminho, `modeChanged`. O app nunca o troca sozinho.
- Uma thread só para `AppController` (a principal, sem `immediate`); o que é lento suspende em outra.
- A câmera e o Landmarker são do processo e só param sem o app à frente. Girar não recria a Activity (`configChanges`).
- Sim/não: o padrão está só em `AppSettings.yesNo` (`:core`); para mudá-lo, mude lá. Quem cuida troca em Ajustes, Direções, sim e não, e fica gravado.
- Permissões: as quatro de `scripts/permissions-allowlist.txt`, nunca `INTERNET`. Mudar a lista é decisão do dono.
- Cópia de segurança e transferência entre aparelhos desligadas: arquivo ou preferência nova continua coberta pelas duas listas em `res/xml`.
- O ONNX Runtime que vem com `:voice` fica fora do APK (`packaging` no build e conferência na CI) até a voz embutida entrar.
- O modelo do rosto entra no build por `gradle/face-landmarker.gradle.kts` (SHA-256 conferido); nunca no git.
- **Créditos:** dependência nova, `.so` novo ou versão nova do MediaPipe pede linha em `assets/creditos/componentes.txt` (o formato está no começo dele), com a licença e o copyright
  lidos na fonte, e a mesma linha em "Créditos do app", no `THIRD_PARTY.md`; o texto, o hash em `scripts/licenses-texts.sha256`. A CI reprova sem isso.
- `versionName` = `0.1.<execução da CI>-<commit>`, mostrado na tela para conferir o APK instalado.

## Como testar
`wiring/PhraseWiringTest`: o editor de frases com repositório, sessão e estimador de verdade. `wiring/PositionWiringTest`: o celular sai do lugar (`FakeCamera.place`) com a trava, a sessão e a voz de verdade, e volta com o meio torto (`Place.by`). `wiring/VerticalWiringTest`: o modo só vertical do começo ao fim, e a calibração que serve ou não a cada modo. `wiring/KeyboardWiringTest`: teclado e dicionário de verdade, com disco lento, quebrado ou mudo. `wiring/ReopenWiringTest`: o app que morre e abre de novo, dois `AppController` sobre o mesmo disco. `wiring/PhraseCopyWiringTest`: a cópia de um celular a outro, com dois discos. `wiring/VoiceSettingsWiringTest`: velocidade e tom, do toque ao exemplo falado e ao disco. `wiring/VoiceStateWiringTest`: a voz que falta, da faixa ao exemplo quando ela chega. `VoiceEnginesTest` (Robolectric): o mesmo com motores de mentira (`FakeEngines`) e o resto de verdade. `wiring/PlacementWiringTest`: de longe demais à frase falada pelo olhar, e a luz (`FakeLight`). `wiring/DiagnosisWiringTest`: o relatório, da campainha, da voz, da câmera e do aparelho às linhas. `wiring/DeviceAlertsWiringTest`: do aparelho (`FakeDevice`) à faixa e à voz. `wiring/BellCheckWiringTest`: o teste da campainha, do toque ao som e à resposta. `./gradlew :app:testDebugUnitTest` (precisa do SDK, a CI roda). `wiring/AppControllerTest` usa `AppRig` (`Person.kt`): câmera, voz e
disco de mentira, com estimador, roteiro e sessão de verdade. `VoiceChainTest`: motor de voz que morre, trava e volta. `MainActivityTest` abre a Activity e o `AppGraph` reais no
Robolectric, onde câmera, voz e áudio falham; `CreditsTest` compara os créditos com o `THIRD_PARTY.md`; `ManifestTest` confere permissões e backup no manifesto mesclado.
