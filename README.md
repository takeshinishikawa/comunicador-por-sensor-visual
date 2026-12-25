# Comunicador por Sensor Visual

> Nome provisório. Projeto em **fase inicial (Fase 0, prova técnica)**: ainda não é um app utilizável e **não deve ser usado com pacientes**.

App Android **gratuito, open source e offline**, em português do Brasil, de Comunicação Aumentativa e Alternativa (CAA) operado pelo **olhar através da câmera frontal** do celular, sem sensor infravermelho. É pensado para pessoas sem fala e com pouco ou nenhum movimento (por exemplo, ELA, síndrome do encarceramento, AVC), com cuidadores e fonoaudiólogos configurando.

## Aviso importante

Este software é uma ferramenta de comunicação. **Não é um dispositivo médico**, não faz diagnóstico nem monitoramento e **não substitui alarme médico** ou supervisão de um cuidador.

## Princípios

- Gratuito e sem limite de uso.
- Funciona sem internet: o app não pede permissão de internet.
- Privacidade: imagens da câmera e pontos do rosto ficam só na memória e nunca são gravados.
- Voz pronta no primeiro uso e cadeia de fallback para nunca ficar mudo.
- O toque do cuidador sempre funciona.
- Feito para rodar bem em celulares de entrada.

## Estado

- Fase 0: prova técnica de câmera, rastreamento do olhar por direção, piscada longa, desempenho e voz em aparelhos de entrada.
- Depois: v1.0 para Android. iOS e Windows estão previstos para versões seguintes, sem data.

## Stack

Kotlin Multiplatform (lógica compartilhada) com câmera, rastreamento (MediaPipe Face Landmarker) e voz nativos por plataforma. Detalhes de módulos, comandos de build e regras de contribuição estão em [`AGENTS.md`](AGENTS.md) e no `AGENTS.md` da pasta de cada módulo.

## Como compilar

```bash
./gradlew allTests                 # testes (funciona sem Android SDK, só módulos puros)
./gradlew :lab:f0:assembleDebug    # app de laboratório da Fase 0 (requer Android SDK)
```

## Segurança e privacidade

Veja [`SECURITY.md`](SECURITY.md) para relatar vulnerabilidades.

## Licença

[MIT](LICENSE). Componentes de terceiros e suas licenças estão em [`THIRD_PARTY.md`](THIRD_PARTY.md) e [`NOTICE`](NOTICE).
