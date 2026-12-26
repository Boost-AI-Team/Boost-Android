package nanbin.boost.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import nanbin.boost.ui.chat.ChatScreen
import nanbin.boost.ui.files.DirectFileHost
import nanbin.boost.ui.home.HomeScreen
import nanbin.boost.ui.pair.PairScreen
import nanbin.boost.ui.sessions.SessionListScreen
import nanbin.boost.ui.settings.SettingsScreen
import nanbin.boost.ui.workspace.WorkspaceScreen

@Composable
fun BoostApp(
    externalFileUri: Uri? = null,
    externalFileToken: Long = 0L,
    onExternalFileConsumed: () -> Unit = {},
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    var phoneFileUri by remember { mutableStateOf<Uri?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            phoneFileUri = uri
        }
    }
    // A file opened from the system file manager ("Open with Boost") or shared
    // to Boost enters the same send flow as the in-app file picker.
    LaunchedEffect(externalFileToken) {
        if (externalFileUri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(externalFileUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            phoneFileUri = externalFileUri
        }
    }

    NavHost(navController = navController, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                onConnect = { mode -> navController.navigate(Routes.pair(mode)) },
                onOpenHub = { hubId -> navController.navigate(Routes.sessions(hubId)) },
                onSettings = { navController.navigate(Routes.SETTINGS) },
                onSendFile = { filePicker.launch(arrayOf("*/*")) },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
        composable(
            route = Routes.PAIR,
            arguments = listOf(navArgument("mode") {
                type = NavType.StringType
                defaultValue = "qr"
            }),
        ) { entry ->
            PairScreen(
                initialMethod = entry.arguments?.getString("mode").orEmpty().ifBlank { "qr" },
                onPaired = { navController.popBackStack() },
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = Routes.SESSIONS,
            arguments = listOf(navArgument("hubId") { type = NavType.StringType }),
        ) { entry ->
            val hubId = entry.arguments?.getString("hubId").orEmpty()
            SessionListScreen(
                hubId = hubId,
                onBack = { navController.popBackStack() },
                onOpenSession = { id, sessionId -> navController.navigate(Routes.chat(id, sessionId)) },
                onOpenWorkspace = { navController.navigate(Routes.workspace(hubId)) },
            )
        }
        composable(
            route = Routes.CHAT,
            arguments = listOf(
                navArgument("hubId") { type = NavType.StringType },
                navArgument("sessionId") { type = NavType.StringType },
            ),
        ) { entry ->
            val hubId = entry.arguments?.getString("hubId").orEmpty()
            val sessionId = entry.arguments?.getString("sessionId").orEmpty()
            ChatScreen(
                hubId = hubId,
                sessionId = sessionId,
                title = "会话 " + sessionId.takeLast(6),
                onBack = { navController.popBackStack() },
                onOpenSessions = {
                    if (navController.previousBackStackEntry?.destination?.route == Routes.SESSIONS) {
                        navController.popBackStack()
                    } else {
                        navController.navigate(Routes.sessions(hubId)) {
                            popUpTo(Routes.CHAT) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                },
                onOpenWorkspace = { navController.navigate(Routes.workspace(hubId)) },
            )
        }
        composable(
            route = Routes.WORKSPACE,
            arguments = listOf(navArgument("hubId") { type = NavType.StringType }),
        ) { entry ->
            val hubId = entry.arguments?.getString("hubId").orEmpty()
            WorkspaceScreen(hubId = hubId, onBack = { navController.popBackStack() })
        }
    }
    DirectFileHost(
        phoneFileUri = phoneFileUri,
        onPhoneFileConsumed = {
            phoneFileUri = null
            if (externalFileUri != null) onExternalFileConsumed()
        },
    )
}

object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val PAIR = "pair/{mode}"
    const val SESSIONS = "sessions/{hubId}"
    const val CHAT = "chat/{hubId}/{sessionId}"
    const val WORKSPACE = "workspace/{hubId}"

    fun sessions(hubId: String) = "sessions/" + hubId
    fun pair(mode: String) = "pair/" + mode
    fun chat(hubId: String, sessionId: String) = "chat/" + hubId + "/" + sessionId
    fun workspace(hubId: String) = "workspace/" + hubId
}
