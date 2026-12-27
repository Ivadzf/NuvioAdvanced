package com.nuvio.app.features.privatehome

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.toContinueWatchingItem
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.private_home_add_from_library_title
import nuvio.composeapp.generated.resources.private_home_all_title
import nuvio.composeapp.generated.resources.private_home_continue_title
import nuvio.composeapp.generated.resources.private_home_empty_message
import nuvio.composeapp.generated.resources.private_home_empty_title
import nuvio.composeapp.generated.resources.private_home_library_title
import nuvio.composeapp.generated.resources.private_home_lock_now
import nuvio.composeapp.generated.resources.private_home_locked_message
import nuvio.composeapp.generated.resources.private_home_locked_title
import nuvio.composeapp.generated.resources.private_home_open_with_pin
import nuvio.composeapp.generated.resources.private_home_remove_action
import nuvio.composeapp.generated.resources.private_home_removed
import nuvio.composeapp.generated.resources.private_home_search_hint
import nuvio.composeapp.generated.resources.private_home_title
import org.jetbrains.compose.resources.stringResource

/**
 * Home privada destravada: continuar assistindo, biblioteca e todos os
 * titulos do cofre, mais adicionar da biblioteca. Tocar abre os
 * detalhes pelo caminho normal (a sessao destravada libera o titulo
 * privado la); tocar play estando aqui dentro guarda o titulo no
 * cofre automaticamente (gancho na casca do app).
 *
 * [isTop] diz se esta rota e a do topo: o voltar do sistema so trava e
 * sai daqui quando ela esta na frente, nunca atras de detalhes/player.
 */
@Composable
internal fun PrivateHomeScreen(
    isTop: Boolean,
    onBack: () -> Unit,
    onOpenMeta: (MetaPreview) -> Unit,
) {
    val privateState by remember {
        PrivateHomeRepository.ensureLoaded()
        PrivateHomeRepository.state
    }.collectAsStateWithLifecycle()
    val tokens = MaterialTheme.nuvio
    var pinDialogVisible by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val libraryUiState by remember {
        LibraryRepository.ensureLoaded()
        LibraryRepository.uiState
    }.collectAsStateWithLifecycle()
    val watchProgressUiState by remember {
        WatchProgressRepository.ensureLoaded()
        WatchProgressRepository.uiState
    }.collectAsStateWithLifecycle()


    fun leave() {
        if (privateState.config.lockOnLeave) {
            PrivateHomeRepository.lockSession()
        }
        onBack()
    }

    PlatformBackHandler(enabled = isTop) { leave() }

    if (!privateState.isActive || privateState.isLocked) {
        NuvioScreen {
            stickyHeader {
                NuvioScreenHeader(
                    title = stringResource(Res.string.private_home_title),
                    onBack = onBack,
                )
            }
            item(key = "private_locked") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = tokens.colors.textMuted,
                        modifier = Modifier.size(40.dp),
                    )
                    Text(
                        text = stringResource(Res.string.private_home_locked_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = tokens.colors.textPrimary,
                    )
                    Text(
                        text = stringResource(Res.string.private_home_locked_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textMuted,
                    )
                    if (privateState.isActive) {
                        Button(onClick = { pinDialogVisible = true }) {
                            Text(stringResource(Res.string.private_home_open_with_pin))
                        }
                    }
                }
            }
        }
        if (pinDialogVisible) {
            PrivateHomePinDialog(
                onDismiss = { pinDialogVisible = false },
                onVerified = { pinDialogVisible = false },
            )
        }
        return
    }

    val removedMessage = stringResource(Res.string.private_home_removed)
    val normalizedQuery = query.trim().lowercase()
    fun matches(name: String): Boolean =
        normalizedQuery.isBlank() || name.lowercase().contains(normalizedQuery)

    val vaultItems = remember(privateState.items, normalizedQuery) {
        privateState.items
            .filter { matches(it.name) }
            .sortedByDescending { it.addedAtEpochMs }
    }
    val continueItems = remember(watchProgressUiState.entries, privateState, normalizedQuery) {
        watchProgressUiState.entries
            .filter { entry ->
                privateState.isPrivate(
                    privateTitleKeys(entry.parentMetaType, entry.parentMetaId),
                ) && matches(entry.title)
            }
            .sortedByDescending { it.lastUpdatedEpochMs }
            .distinctBy { "${it.parentMetaType}:${it.parentMetaId}" }
            .map { it.toContinueWatchingItem() }
    }
    val libraryVaultItems = remember(libraryUiState.items, privateState, normalizedQuery) {
        libraryUiState.items.filter { item ->
            privateState.isPrivate(item.privateKeys()) && matches(item.name)
        }
    }
    val addableLibraryItems = remember(libraryUiState.items, privateState, normalizedQuery) {
        libraryUiState.items.filter { item ->
            !privateState.isPrivate(item.privateKeys()) && matches(item.name)
        }
    }

    NuvioScreen {
        stickyHeader {
            NuvioScreenHeader(
                title = stringResource(Res.string.private_home_title),
                onBack = { leave() },
                actions = {
                    IconButton(
                        onClick = {
                            PrivateHomeRepository.lockSession()
                            onBack()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = stringResource(
                                Res.string.private_home_lock_now,
                            ),
                            tint = tokens.colors.textPrimary,
                        )
                    }
                },
            )
        }
        item(key = "private_search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                placeholder = {
                    Text(stringResource(Res.string.private_home_search_hint))
                },
            )
        }
        if (privateState.items.isEmpty()) {
            item(key = "private_empty") {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.private_home_empty_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = tokens.colors.textPrimary,
                    )
                    Text(
                        text = stringResource(Res.string.private_home_empty_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textMuted,
                    )
                }
            }
        }
        if (continueItems.isNotEmpty()) {
            item(key = "private_continue") {
                PrivateSectionTitle(stringResource(Res.string.private_home_continue_title))
                LazyRow(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = continueItems,
                        key = { "cw:${it.parentMetaType}:${it.parentMetaId}" },
                    ) { item ->
                        PrivatePosterCard(
                            name = item.title,
                            subtitle = item.subtitle,
                            poster = item.poster ?: item.imageUrl,
                            onClick = {
                                onOpenMeta(
                                    MetaPreview(
                                        id = item.parentMetaId,
                                        type = item.parentMetaType,
                                        name = item.title,
                                        poster = item.poster,
                                    ),
                                )
                            },
                            onRemove = {
                                PrivateHomeRepository.removeItem(item.privateKeys())
                                NuvioToastController.show(removedMessage)
                            },
                        )
                    }
                }
            }
        }
        if (libraryVaultItems.isNotEmpty()) {
            item(key = "private_library") {
                PrivateSectionTitle(stringResource(Res.string.private_home_library_title))
                LazyRow(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = libraryVaultItems,
                        key = { "lib:${it.type}:${it.id}" },
                    ) { item ->
                        PrivatePosterCard(
                            name = item.name,
                            subtitle = item.releaseInfo,
                            poster = item.poster,
                            onClick = {
                                onOpenMeta(
                                    MetaPreview(
                                        id = item.id,
                                        type = item.type,
                                        name = item.name,
                                        poster = item.poster,
                                    ),
                                )
                            },
                            onRemove = {
                                PrivateHomeRepository.removeItem(item.privateKeys())
                                NuvioToastController.show(removedMessage)
                            },
                        )
                    }
                }
            }
        }
        if (vaultItems.isNotEmpty()) {
            item(key = "private_all") {
                PrivateSectionTitle(stringResource(Res.string.private_home_all_title))
                LazyRow(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = vaultItems,
                        key = { "vault:${it.type}:${it.id}" },
                    ) { item ->
                        PrivatePosterCard(
                            name = item.name,
                            subtitle = null,
                            poster = item.poster,
                            onClick = {
                                onOpenMeta(
                                    MetaPreview(
                                        id = item.id,
                                        type = item.type,
                                        name = item.name,
                                        poster = item.poster,
                                    ),
                                )
                            },
                            onRemove = {
                                PrivateHomeRepository.removeItem(
                                    item.keys.ifEmpty {
                                        privateTitleKeys(item.type, item.id)
                                    },
                                )
                                NuvioToastController.show(removedMessage)
                            },
                        )
                    }
                }
            }
        }
        if (addableLibraryItems.isNotEmpty()) {
            item(key = "private_add_library") {
                PrivateSectionTitle(
                    stringResource(Res.string.private_home_add_from_library_title),
                )
                LazyRow(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = addableLibraryItems,
                        key = { "add:${it.type}:${it.id}" },
                    ) { item ->
                        PrivatePosterCard(
                            name = item.name,
                            subtitle = item.releaseInfo,
                            poster = item.poster,
                            onClick = {
                                PrivateHomeRepository.addItem(item.toPrivateHomeItem())
                            },
                            onRemove = null,
                            showAddBadge = true,
                        )
                    }
                }
            }
        }
        item(key = "private_bottom_spacer") {
            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
private fun PrivateSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.nuvio.colors.textPrimary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun PrivatePosterCard(
    name: String,
    subtitle: String?,
    poster: String?,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?,
    showAddBadge: Boolean = false,
) {
    val tokens = MaterialTheme.nuvio
    Column(modifier = Modifier.width(120.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick),
        ) {
            if (!poster.isNullOrBlank()) {
                NuvioAsyncImage(
                    imageUrl = poster,
                    contentDescription = name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = name.take(1).uppercase(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = tokens.colors.textMuted,
                    )
                }
            }
            if (showAddBadge) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = tokens.colors.textPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(20.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.LockOpen,
                        contentDescription = stringResource(
                            Res.string.private_home_remove_action,
                        ),
                        tint = tokens.colors.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
