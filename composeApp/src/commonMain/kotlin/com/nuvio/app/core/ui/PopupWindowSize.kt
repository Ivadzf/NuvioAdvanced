package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable

/**
 * iOS: depois que o player gira a tela, popup (dialog/folha) pode abrir
 * com o tamanho de janela antigo e ficar fora do lugar; forca o layout
 * quando a orientacao real difere da que o Compose conhece. Android: nada.
 */
@Composable
internal expect fun RefreshPopupWindowSize()
