# Avisos de terceiros

## Presets de shader do Libmpv (FSR / vibrance)

A ideia dos presets de shader selecionáveis no player — incluindo os
presets **FSR** (nitidez adaptativa no espírito do RCAS) e **Vibrance**
(saturação seletiva) adicionados no Lote 2 — vem dos presets de shader
do **MKCinema**, projeto sob a **GNU General Public License (GPL)**.
Crédito ao MKCinema pela referência.

Os shaders `Nuvio_FSR_RCAS.glsl` e `Nuvio_Vibrance.glsl`
(`composeApp/src/androidMain/assets/anime4k/`) são implementação
própria, escrita para o hook `MAIN` do libmpv neste app, seguindo o
mesmo padrão dos demais presets (sharpen/deband/upscale). Este arquivo
registra a origem da ideia e a licença do projeto de referência.
