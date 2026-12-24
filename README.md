<p align="center">
    <img src="branding/logo-advanced.png" alt="Nuvio Advanced" width="480">
</p>

# Nuvio Advanced

Fork refinada do [Nuvio](https://github.com/NuvioMedia/NuvioMobile) para **Android**, com foco em português brasileiro e em fontes que funcionam de verdade no aparelho.

> **Não oficial.** Este projeto não é afiliado à equipe do Nuvio nem suportado por ela. Bugs encontrados aqui devem ser reportados neste repositório, não no projeto original — a menos que também aconteçam no app oficial.

O Nuvio Advanced continua usando a conta e o servidor do Nuvio (`api.nuvio.tv`): login, perfis e biblioteca funcionam como no app original. O que muda é o app: identidade, pacote (`com.nuvio.advanced`), assinatura, atualizações e roadmap próprios, sem depender totalmente das atualizações do Nuvio ou da Enhanced.

## O que o Advanced traz

- **TV ao vivo completa** — listas M3U, Xtream e portal Stalker configurados pelo usuário, com aba de esportes e guia de programação (EPG XMLTV). Quando a lista não traz guia, entra o **guia brasileiro de reserva** (epgshare01 BR1/BR2) com casamento de canais por nome, apelido e afiliada, e correção manual por canal.
- **Fontes ordenadas por áudio primeiro** — Dublado/Dual Áudio na frente, depois Legendado, depois Original; qualidade decide dentro do grupo.
- **Qualidade real sondada** — o app prova a resolução no segmento do vídeo (não confia no rótulo nem no papel da playlist) e mostra o selo com a qualidade de verdade. Fonte provada passa na frente de fonte só declarada.
- **Áudio de outras fontes** — tocar o vídeo de uma fonte com o áudio de outra (ex.: vídeo 4K legendado + áudio dublado), mantendo a variante de vídeo que já estava tocando.
- **Player ExoPlayer + Libmpv** — troca de motor, Anime4K e presets de shader no Libmpv (nitidez, deband, upscale), legendas, PiP e o resto do player do Nuvio.
- **Português completo** — interface inteira em português, incluindo as partes que a base Enhanced só tinha em inglês.
- **Identidade própria** — logo verde/amarelo/azul, nome e pacote próprios; instala ao lado do Nuvio oficial e da Enhanced.

Traga suas próprias fontes (addons compatíveis com Stremio/Nuvio, listas de TV ao vivo). O app organiza tudo com arte, avaliações, legendas e seu ponto salvo em cada tela.

## Instalação

Por enquanto o Nuvio Advanced é **só Android** (celular e tablet; sem Android TV por enquanto).



Para build local de debug, com Android Studio e o SDK instalados:

```bash
git clone https://github.com/Ivadzf/NuvioAdvanced.git
cd NuvioAdvanced
git checkout enhanced
./gradlew :androidApp:assembleFullDebug
```

## Créditos

- [NuvioMedia/NuvioMobile](https://github.com/NuvioMedia/NuvioMobile) — o Nuvio original; todo o crédito pelo app base é da equipe e dos contribuidores dele.
- [luqmanfadlli/NuvioMobile-Enhanced](https://github.com/luqmanfadlli/NuvioMobile-Enhanced) — a fork Enhanced, base direta deste projeto (TV ao vivo, Smart Streams e muito do polimento vieram dela).

Este repositório só refina e adiciona sobre o trabalho deles. Se você gosta do Nuvio, [apoie o projeto original](https://nuvio.tv/support).

## Licença

[GNU General Public License v3.0](./LICENSE) — a mesma do projeto original.
