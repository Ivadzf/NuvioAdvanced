package com.nuvio.app.core.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Android TV (fase 1): disciplina de foco D-pad sem tocar no mobile.
 *
 * Tudo aqui e gated por [rememberIsTvFormFactor]: no celular/tablet os
 * modificadores devolvem o receiver intacto (sem anel, sem escala, sem
 * interceptar tecla), entao o comportamento de toque nao muda.
 *
 * Deteccao (actual Android): UiMode televisao OU feature Leanback OU
 * pacote com sufixo ".tv" (flavor formfactor tv, quando existir). Nao
 * depende de BuildConfig/flavor, entao funciona no APK atual instalado
 * numa TV e continua valendo quando o flavor tv nascer.
 */
@Composable
expect fun rememberIsTvFormFactor(): Boolean

/**
 * Requesters compartilhados Home <-> sidebar de TV. A sidebar mora em
 * MainTabsDestination e as fileiras em HomeScreen; sem um alvo comum,
 * direita a partir da sidebar dependia so da busca espacial, que nao
 * sai da coluna (hero full-width sobrepoe a sidebar no eixo x e os
 * cards da primeira fileira nao sobrepoem os icones no eixo y).
 * Uma Home so por vez: singleton e seguro.
 */
object TvHomeFocusRequesters {
    /** Primeiro item da primeira fileira visivel da Home. */
    val firstRowItem = FocusRequester()
    /** Item Home da sidebar. */
    val sidebarHome = FocusRequester()
    /** Alvo clicavel do hero de TV. */
    val hero = FocusRequester()
}

/**
 * Liga um requester + destinos direcionais explicitos num no focavel.
 * Aplicar ANTES do clickable/combinedClickable. Destino null = busca
 * espacial normal naquela direcao. No mobile devolve o receiver.
 */
@Composable
fun Modifier.tvFocusTarget(
    requester: FocusRequester? = null,
    left: FocusRequester? = null,
    right: FocusRequester? = null,
    up: FocusRequester? = null,
    down: FocusRequester? = null,
): Modifier {
    val isTv = rememberIsTvFormFactor()
    if (!isTv) return this
    var result: Modifier = this
    if (requester != null) result = result.focusRequester(requester)
    if (left != null || right != null || up != null || down != null) {
        result = result.focusProperties {
            if (left != null) this.left = left
            if (right != null) this.right = right
            if (up != null) this.up = up
            if (down != null) this.down = down
        }
    }
    return result
}

/**
 * Pede foco inicial pra um requester compartilhado (ja ligado via
 * [tvFocusTarget] no mesmo no). Retry longo: a primeira fileira pode
 * compor segundos depois da sidebar (dados chegando) e o pedido unico
 * antigo morria antes dela existir, deixando o foco preso na sidebar.
 */
@Composable
fun Modifier.tvInitialFocus(requester: FocusRequester, enabled: Boolean = true): Modifier {
    val isTv = rememberIsTvFormFactor()
    LaunchedEffect(enabled, isTv, requester) {
        if (enabled && isTv) {
            repeat(25) {
                val ok = runCatching { requester.requestFocus() }.getOrDefault(false)
                if (ok) return@LaunchedEffect
                delay(160L)
            }
        }
    }
    return this
}

/**
 * Foco visivel de TV: anel na cor focusRing do tema + leve escala.
 * Aplicar ANTES do clickable/selectable (ou no modifier de um Button,
 * onde hasFocus enxerga o descendente focado).
 */
@Composable
fun Modifier.tvFocusRing(
    shape: Shape = RoundedCornerShape(12.dp),
    focusedScale: Float = 1.04f,
): Modifier {
    val isTv = rememberIsTvFormFactor()
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "tv_focus_scale",
    )
    if (!isTv) return this
    val ringColor = MaterialTheme.themePalette.focusRing
    return this
        .onFocusChanged { focused = it.hasFocus }
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .border(
            width = if (focused) 3.dp else 0.dp,
            color = ringColor,
            shape = shape,
        )
}

/**
 * Foco inicial de uma tela critica na TV (primeiro perfil, Play dos
 * detalhes, hero da Home). No mobile nao pede foco nenhum.
 * [enabled] permite ligar so no item certo (ex.: indice 0) e so quando
 * o conteudo ja existe.
 */
@Composable
fun Modifier.tvInitialFocus(enabled: Boolean = true): Modifier {
    val isTv = rememberIsTvFormFactor()
    val requester = remember { FocusRequester() }
    LaunchedEffect(enabled, isTv) {
        if (enabled && isTv) {
            // A fileira pode compor depois do hero (dados chegando):
            // tenta de novo por ~1s em vez de desistir na primeira.
            repeat(25) {
                val ok = runCatching { requester.requestFocus() }.getOrDefault(false)
                if (ok) return@LaunchedEffect
                delay(160L)
            }
        }
    }
    if (!isTv) return this
    return this.focusRequester(requester)
}

/**
 * Restauracao de foco: aplicado num contêiner (fileira da Home, lista
 * de fontes), lembra qual filho tinha foco e devolve pra ele quando o
 * foco volta ao contêiner (voltar de detalhes/sheet), em vez de pular
 * pro primeiro item.
 */
@Composable
fun Modifier.tvFocusRestorer(): Modifier {
    val isTv = rememberIsTvFormFactor()
    if (!isTv) return this
    return this.focusRestorer()
}

/**
 * Segurar OK (ou tecla Menu) = o mesmo menu do segurar-poster no toque.
 *
 * - Menu: dispara na hora.
 * - OK/Enter segurado por [longPressMillis]: dispara [onLongClick] e
 *   consome o KeyUp, pra nao virar clique curto ao soltar.
 * - OK curto: nao consome nada; o clickable/combinedClickable recebe
 *   o clique normal.
 *
 * No mobile devolve o receiver intacto: segurar com o dedo continua
 * sendo o onLongClick do combinedClickable.
 */
@Composable
fun Modifier.tvLongOk(
    onLongClick: (() -> Unit)?,
    longPressMillis: Long = 450L,
): Modifier {
    val isTv = rememberIsTvFormFactor()
    val currentOnLongClick by rememberUpdatedState(onLongClick)
    val scope = rememberCoroutineScope()
    var pendingJob by remember { mutableStateOf<Job?>(null) }
    var longFired by remember { mutableStateOf(false) }
    if (!isTv || onLongClick == null) return this
    return this.onPreviewKeyEvent { event ->
        when (event.key) {
            Key.Menu -> {
                if (event.type == KeyEventType.KeyDown) {
                    currentOnLongClick?.invoke()
                }
                true
            }
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                when (event.type) {
                    KeyEventType.KeyDown -> {
                        if (longFired) {
                            // Repeticao da tecla ja segurada: consome.
                            true
                        } else {
                            if (pendingJob == null) {
                                pendingJob = scope.launch {
                                    delay(longPressMillis)
                                    longFired = true
                                    currentOnLongClick?.invoke()
                                }
                            }
                            false
                        }
                    }
                    KeyEventType.KeyUp -> {
                        pendingJob?.cancel()
                        pendingJob = null
                        if (longFired) {
                            longFired = false
                            // Consome pra nao disparar o clique curto.
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
            else -> false
        }
    }
}
