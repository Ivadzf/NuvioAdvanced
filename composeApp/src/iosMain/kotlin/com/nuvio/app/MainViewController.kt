package com.nuvio.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.uikit.OnFocusBehavior
import androidx.compose.ui.window.ComposeUIViewController
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.LocalVerticalBarPadding
import com.nuvio.app.core.ui.LocalVerticalBarWidth
import com.nuvio.app.core.ui.NativeProfileSwitcherController
import com.nuvio.app.features.profiles.ProfileBiometricAuth
import com.nuvio.app.features.autosync.AutoSyncPreferencesIos
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.LibraryToolbarItem
import com.nuvio.app.navigation.LocalLibraryToolbarItem
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ptr
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.NSDate
import platform.Foundation.NSUserDefaults
import platform.Foundation.distantPast
import platform.Security.SecItemDelete
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.UIKit.UIColor
import platform.UIKit.UIViewController
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

private val nuvioBackgroundColor = UIColor(red = 0.051, green = 0.051, blue = 0.051, alpha = 1.0)

@Suppress("unused")
fun MainViewController(): UIViewController = nuvioComposeViewController {
    App()
}

@Suppress("unused")
fun MainViewController(
    initialTabName: String,
    useNativeTabBar: Boolean,
    useTabletFloatingTabBar: Boolean,
    onNavigate: (AppRoute, Boolean) -> Unit,
    onGoBack: () -> Unit,
    onReplace: (AppRoute) -> Unit,
    onActivate: (String) -> Unit,
    onTabTitles: (String, String, String, String, String, String) -> Unit,
    appGateController: AppGateController,
    verticalBar: VerticalBar,
): UIViewController {
    val initialTab = AppScreenTab.fromName(initialTabName)
    return nuvioComposeViewController(verticalBar) {
        App(
            initialTab = initialTab,
            useNativeNavigation = true,
            useNativeTabBar = useNativeTabBar,
            useTabletFloatingTabBar = useTabletFloatingTabBar,
            ownsAppRuntime = initialTab == AppScreenTab.Home,
            bypassAppGate = true,
            onNavigate = onNavigate,
            onGoBack = onGoBack,
            onReplace = onReplace,
            onActivate = { tab -> onActivate(tab.name) },
            onTabTitles = onTabTitles,
            appGateController = appGateController,
        )
    }
}

@Suppress("unused")
fun ScreenViewController(
    route: AppRoute,
    onNavigate: (AppRoute, Boolean) -> Unit,
    onGoBack: () -> Unit,
    onReplace: (AppRoute) -> Unit,
    onActivate: (String) -> Unit,
    appGateController: AppGateController,
    useNativeTabBar: Boolean = false,
    useTabletFloatingTabBar: Boolean = false,
    verticalBar: VerticalBar,
    hinge: Hinge,
    libraryToolbarItem: LibraryToolbarItem,
): UIViewController = nuvioComposeViewController(verticalBar, hinge) {
    CompositionLocalProvider(LocalLibraryToolbarItem provides libraryToolbarItem) {
        App(
            initialRoute = route,
            useNativeNavigation = true,
            useNativeTabBar = useNativeTabBar,
            useTabletFloatingTabBar = useTabletFloatingTabBar,
            ownsAppRuntime = false,
            bypassAppGate = true,
            onNavigate = onNavigate,
            onGoBack = onGoBack,
            onReplace = onReplace,
            onActivate = { tab -> onActivate(tab.name) },
            appGateController = appGateController,
        )
    }
}

@Suppress("unused")
@OptIn(ExperimentalComposeUiApi::class)
fun AppGateViewController(
    appGateController: AppGateController,
    nativeProfileSwitcherController: NativeProfileSwitcherController,
    onActivate: (String) -> Unit,
    onAppReady: (Boolean) -> Unit,
    onMainContentMountChanged: (Boolean) -> Unit,
    onMainContentVisibleChanged: (Boolean) -> Unit,
    verticalBar: VerticalBar,
): UIViewController = ComposeUIViewController(
    configure = {
        onFocusBehavior = OnFocusBehavior.DoNothing
        opaque = false
    },
    content = {
        CompositionLocalProvider(LocalVerticalBarPadding provides verticalBar.padding) {
            AppGateOverlay(
                onActivate = { tab -> onActivate(tab.name) },
                onAppReady = onAppReady,
                onMainContentMountChanged = onMainContentMountChanged,
                onMainContentVisibleChanged = onMainContentVisibleChanged,
                nativeProfileSwitcherController = nativeProfileSwitcherController,
                appGateController = appGateController,
            )
        }
    },
).apply {
    ProfileBiometricAuth.initialize(this)
    view.backgroundColor = UIColor.clearColor
}

private fun nuvioComposeViewController(
    verticalBar: VerticalBar = VerticalBar(),
    hinge: Hinge = Hinge(),
    content: @androidx.compose.runtime.Composable () -> Unit,
): UIViewController {
    AutoSyncPreferencesIos.initialize()
    clearLegacyDiscordRpcState()
    return ComposeUIViewController(
        configure = { onFocusBehavior = OnFocusBehavior.DoNothing },
        content = {
            CompositionLocalProvider(
                LocalVerticalBarPadding provides verticalBar.padding,
                LocalVerticalBarWidth provides verticalBar.width,
                LocalFold provides hinge.fold,
                content = content,
            )
        },
    ).apply {
        ProfileBiometricAuth.initialize(this)
        view.backgroundColor = nuvioBackgroundColor
    }
}

/**
 * Discord Rich Presence was removed (it signed in with the user's account
 * token, which can get the account suspended). Anyone who had connected
 * still has the token, settings and login session saved; wipe them once,
 * the first time this version opens.
 */
@OptIn(ExperimentalForeignApi::class)
private fun clearLegacyDiscordRpcState() {
    val defaults = NSUserDefaults.standardUserDefaults
    val settingsKey = "discord_rpc_settings_payload"
    val userKey = "discord_rpc_user_payload"
    if (defaults.stringForKey(settingsKey) == null && defaults.stringForKey(userKey) == null) return
    defaults.removeObjectForKey(settingsKey)
    defaults.removeObjectForKey(userKey)
    runCatching {
        val service = CFStringCreateWithCString(null, "com.nuvio.media.discord", kCFStringEncodingUTF8)
        val account = CFStringCreateWithCString(null, "token", kCFStringEncodingUTF8)
        val query = CFDictionaryCreateMutable(
            null,
            0L,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        )
        if (service != null && account != null && query != null) {
            CFDictionarySetValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionarySetValue(query, kSecAttrService, service)
            CFDictionarySetValue(query, kSecAttrAccount, account)
            SecItemDelete(query)
        }
        if (query != null) CFRelease(query)
        if (account != null) CFRelease(account)
        if (service != null) CFRelease(service)
    }
    // The login WebView session lived in the default website data store;
    // clear it like the old logout did.
    dispatch_async(dispatch_get_main_queue()) {
        WKWebsiteDataStore.defaultDataStore().removeDataOfTypes(
            dataTypes = WKWebsiteDataStore.allWebsiteDataTypes(),
            modifiedSince = NSDate.distantPast,
            completionHandler = {},
        )
    }
}
