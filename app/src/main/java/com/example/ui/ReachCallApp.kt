package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.auth.attemptAutoSignIn
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.model.UserRole
import com.example.data.repository.JourneyRepository
import com.example.data.repository.PairingRepository
import com.example.data.repository.UserPreferencesRepository
import com.example.service.CallPhase
import com.example.service.IncomingCallController
import com.example.ui.auth.AuthScreen
import com.example.ui.child.ChildPairingScreen
import com.example.ui.child.ChildPairingViewModel
import com.example.ui.child.ChildSetupScreen
import com.example.ui.child.ChildSetupViewModel
import com.example.ui.parent.IncomingCallActivity
import com.example.ui.parent.ParentPairingScreen
import com.example.ui.parent.ParentPairingViewModel
import com.example.ui.permissions.PermissionsChecklistScreen
import com.example.ui.role.RoleSelectionScreen
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

private const val ROUTE_ROLE_SELECTION = "role_selection"
private const val ROUTE_PARENT_PAIRING = "parent_pairing"
private const val ROUTE_CHILD_PAIRING = "child_pairing"
private const val ROUTE_CHILD_SETUP = "child_setup/{pairCode}"
private const val ROUTE_PERMISSIONS_CHECKLIST = "permissions_checklist/{role}"

@Composable
fun ReachCallApp() {
    val auth = remember { Firebase.auth }
    val currentUser by auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var isCheckingSession by remember { mutableStateOf(auth.currentUser == null) }
    val activeIncomingCall by IncomingCallController.callState.collectAsStateWithLifecycle()

    LaunchedEffect(activeIncomingCall?.eventId, activeIncomingCall?.phase) {
        val call = activeIncomingCall
        if (call != null && call.phase != CallPhase.ENDED) {
            runCatching {
                context.startActivity(
                    IncomingCallActivity.createIntent(
                        context = context,
                        pairCode = call.pairCode,
                        eventId = call.eventId,
                        childName = call.childName,
                        stopName = call.stopName,
                        autoAnswer = false,
                    )
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        // Allow MainActivity's initial SurfaceSyncGroup frame to commit cleanly before CredentialManager IPC
        withFrameNanos { }
        if (auth.currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = { isCheckingSession = false },
                onUnauthenticated = { isCheckingSession = false },
                scope = scope,
            )
        } else {
            isCheckingSession = false
        }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(
            isCheckingSession = isCheckingSession,
            onAuthSuccess = { isCheckingSession = false },
        )
    } else {
        key(user.uid) {
            AuthenticatedFlow(
                currentUserId = user.uid,
                userEmail = user.email,
                onSignOutRequested = { onBeforeSignOut ->
                    signOut(
                        credentialManager = credentialManager,
                        scope = scope,
                        onBeforeSignOut = onBeforeSignOut,
                    )
                },
            )
        }
    }
}

@Composable
private fun AuthenticatedFlow(
    currentUserId: String,
    userEmail: String?,
    onSignOutRequested: (onBeforeSignOut: suspend () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefsRepository = remember(context) { UserPreferencesRepository(context.applicationContext) }
    val preferences by prefsRepository.preferences.collectAsStateWithLifecycle(initialValue = null)

    val currentPrefs = preferences
    if (currentPrefs == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        return
    }

    val navController = rememberNavController()
    val initialRoute = remember {
        when (currentPrefs.role) {
            UserRole.PARENT -> ROUTE_PARENT_PAIRING
            UserRole.CHILD -> ROUTE_CHILD_PAIRING
            UserRole.UNSELECTED -> ROUTE_ROLE_SELECTION
        }
    }

    NavHost(
        navController = navController,
        startDestination = initialRoute,
    ) {
        composable(ROUTE_ROLE_SELECTION) {
            RoleSelectionScreen(
                userEmail = userEmail,
                onSelectParent = {
                    scope.launch {
                        prefsRepository.setRole(UserRole.PARENT)
                        navController.navigate(ROUTE_PARENT_PAIRING) {
                            popUpTo(ROUTE_ROLE_SELECTION) { inclusive = true }
                        }
                    }
                },
                onSelectChild = {
                    scope.launch {
                        prefsRepository.setRole(UserRole.CHILD)
                        navController.navigate(ROUTE_CHILD_PAIRING) {
                            popUpTo(ROUTE_ROLE_SELECTION) { inclusive = true }
                        }
                    }
                },
                onSignOut = {
                    onSignOutRequested {
                        prefsRepository.clearAllRoleAndPairing()
                    }
                },
            )
        }

        composable(ROUTE_PARENT_PAIRING) {
            val parentViewModel: ParentPairingViewModel = viewModel(
                key = "parent_$currentUserId",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        ParentPairingViewModel(
                            pairingRepository = PairingRepository(db),
                            journeyRepository = JourneyRepository(db),
                            prefsRepository = UserPreferencesRepository(app),
                            currentUserId = currentUserId,
                        )
                    }
                },
            )

            ParentPairingScreen(
                viewModel = parentViewModel,
                onOpenPermissions = {
                    navController.navigate("permissions_checklist/${UserRole.PARENT.name}")
                },
                onSwitchRole = {
                    navController.navigate(ROUTE_ROLE_SELECTION) {
                        popUpTo(ROUTE_PARENT_PAIRING) { inclusive = true }
                    }
                },
            )
        }

        composable(ROUTE_CHILD_PAIRING) {
            val childViewModel: ChildPairingViewModel = viewModel(
                key = "child_$currentUserId",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        ChildPairingViewModel(
                            pairingRepository = PairingRepository(db),
                            journeyRepository = JourneyRepository(db),
                            prefsRepository = UserPreferencesRepository(app),
                            currentUserId = currentUserId,
                        )
                    }
                },
            )

            ChildPairingScreen(
                viewModel = childViewModel,
                onOpenSetup = { pairCode ->
                    navController.navigate("child_setup/$pairCode")
                },
                onOpenPermissions = {
                    navController.navigate("permissions_checklist/${UserRole.CHILD.name}")
                },
                onSwitchRole = {
                    navController.navigate(ROUTE_ROLE_SELECTION) {
                        popUpTo(ROUTE_CHILD_PAIRING) { inclusive = true }
                    }
                },
            )
        }

        composable(
            route = ROUTE_CHILD_SETUP,
            arguments = listOf(navArgument("pairCode") { type = NavType.StringType }),
        ) { backStackEntry ->
            val pairCode = backStackEntry.arguments?.getString("pairCode").orEmpty()
            val setupViewModel: ChildSetupViewModel = viewModel(
                key = "child_setup_${currentUserId}_$pairCode",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        ChildSetupViewModel(
                            pairingRepository = PairingRepository(db),
                            journeyRepository = JourneyRepository(db),
                            prefsRepository = UserPreferencesRepository(app),
                            pairCode = pairCode,
                            currentUserId = currentUserId,
                        )
                    }
                },
            )

            ChildSetupScreen(
                viewModel = setupViewModel,
                onBack = { navController.popBackStack() },
            )
        }

        composable(
            route = ROUTE_PERMISSIONS_CHECKLIST,
            arguments = listOf(navArgument("role") { type = NavType.StringType }),
        ) { backStackEntry ->
            val role = UserRole.fromStored(backStackEntry.arguments?.getString("role"))
            PermissionsChecklistScreen(
                role = role,
                onBack = { navController.popBackStack() },
            )
        }
    }
}
