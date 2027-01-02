# Comunicador por Sensor Visual

> Nome provisório. Projeto em **fase inicial (Fase 0, prova técnica)**: ainda não é um app utilizável e **não deve ser usado com pacientes**.

App Android **gratuito, open source e offline**, em português do Brasil, de Comunicação Aumentativa e Alternativa (CAA) operado pelo **olhar através da câmera frontal** do celular, sem sensor infravermelho. É pensado para pessoas sem fala e com pouco ou nenhum movimento (por exemplo, ELA, síndrome do encarceramento, AVC), com cuidadores e fonoaudiólogos configurando.

## Aviso importante

Este software é uma ferramenta de comunicação. **Não é um dispositivo médico**, não faz diagnóstico nem monitoramento e **não substitui alarme médico** ou supervisão de um cuidador.

## Princípios

- Gratuito e sem limite de uso.
- Funciona sem internet: o app não pede permissão de internet.
- Privacidade: imagens da câmera e pontos do rosto ficam só na memória e nunca são gravados.
- Usa a voz em português do Brasil instalada no celular, sem internet. Sem ela, o app mostra o texto na tela e toca um som, mas não fala. Nesse caso, avisa e mostra a quem cuida como instalar a voz.
- O toque do cuidador sempre funciona.
- Meta: rodar bem em celulares de entrada. Ainda não foi testado em um.

## Estado

- Em desenvolvimento, só em versão de teste: nenhuma versão foi publicada.
- O app de teste já tem frases por categoria, sim ou não, teclado, campainha e pausa, por toque e pelo olhar. O editor de frases é só por toque, para quem cuida.
- A Fase 0 (prova técnica) continua aberta: o olhar, a voz e o desempenho ainda estão sendo testados em aparelhos.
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

[MIT](LICENSE). Componentes de terceiros e suas licenças estão em [`THIRD_PARTY.md`](THIRD_PARTY.md), em [`NOTICE`](NOTICE) e no app, em Ajustes → App e celular → Créditos e licenças.
