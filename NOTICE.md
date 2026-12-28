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

## DLNA (transmitir para TV sem Chromecast)

O suporte a DLNA/UPnP ("Play to") adicionado em dezembro de 2026 é
adaptado do suporte a DLNA do **MKCinema**, de Dee Lavish
(https://github.com/itbelikethatbruh/MKCinema), projeto sob a
**GNU General Public License v3** com termos adicionais da seção 7.
Este app é baseado em parte nesse trabalho: a descoberta SSDP e o
controle SOAP (AVTransport/RenderingControl) seguem o desenho do
`Dlna.java` original, reescritos em Kotlin para o player do Advanced
(modificado em dezembro de 2026). O nome e o logo do MKCinema não são
usados aqui.

## Dolby Vision perfil 7 -> 8.1

A conversão de Dolby Vision perfil 7 para 8.1 no player Android
(adicionada em dezembro de 2026, `PlayerDv81.android.kt`) é adaptada
do `DvRpu`/`DvFallback` do **MKCinema**, de Dee Lavish
(https://github.com/itbelikethatbruh/MKCinema), projeto sob a
**GNU General Public License v3** com termos adicionais da seção 7.
Este app é baseado em parte nesse trabalho: a reescrita do RPU segue o
desenho do original, reescrito em Kotlin, movido do renderer para um
wrapper de extractor e modificado em dezembro de 2026. O nome e o logo
do MKCinema não são usados aqui.

A reescrita do RPU segue a conversão "mode 2" do **dovi_tool**, de
quietvoid (https://github.com/quietvoid/dovi_tool), sob a **MIT
License** (Copyright (c) quietvoid). Os vetores de teste em
`PlayerDv81Test.kt` são RPUs dos arquivos de teste do dovi_tool, com o
resultado esperado da conversão mode 2 dele, sob a mesma licença MIT.

## AirPlay (transmitir para Apple TV)

O suporte a AirPlay de vídeo adicionado em dezembro de 2026 é adaptado
do suporte a AirPlay do **MKCinema**, de Dee Lavish
(https://github.com/itbelikethatbruh/MKCinema), projeto sob a
**GNU General Public License v3** com termos adicionais da seção 7.
Este app é baseado em parte nesse trabalho: o pareamento HomeKit
(pair-setup SRP-6a/Ed25519, pair-verify X25519, canal ChaCha20-Poly1305)
e a sessão RTSP/HTTP seguem o desenho do `AirPlay.java` original,
reescritos em Kotlin para o player do Advanced (modificado em dezembro
de 2026). O nome e o logo do MKCinema não são usados aqui.

Os passos do protocolo seguem o **pyatv**, de postlund
(https://github.com/postlund/pyatv), sob a **MIT License**.
