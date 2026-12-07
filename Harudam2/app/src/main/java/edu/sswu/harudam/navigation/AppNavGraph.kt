package edu.sswu.harudam.navigation

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.saveable.rememberSaveable
import edu.sswu.harudam.viewmodel.TravelViewModel
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import edu.sswu.harudam.AuthRepository
import edu.sswu.harudam.ui.screens.HomeScreen
import edu.sswu.harudam.ui.screens.LoginScreen
import edu.sswu.harudam.ui.screens.SignUpScreen
import edu.sswu.harudam.viewmodel.AuthViewModel
import edu.sswu.harudam.ui.screens.TripInfoInputScreen
import edu.sswu.harudam.ui.screens.TripScheduleScreen
import edu.sswu.harudam.ui.screens.ResultScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private object Routes {
    const val LOGIN = "login"
    const val SIGN_UP = "signup"
    const val HOME = "home"
    const val CREATE_TRIP = "create_trip"
    const val TRIP_SCHEDULE = "trip_schedule"
    const val RESULT = "result"
}

@Composable
fun AppNavGraph(sharedLink: String? = null, onSharedLinkConsumed: () -> Unit = {}) {
    val navController = rememberNavController()
    val authViewModel: AuthViewModel = viewModel()
    val travel: TravelViewModel = viewModel()
    var selectedTripId by rememberSaveable { mutableStateOf<String?>(null) }
    val repository = remember { AuthRepository() }
    val startDestination = remember {
        if (repository.isLoggedIn()) Routes.HOME else Routes.LOGIN
    }

    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val activity = LocalActivity.current
    val context = LocalContext.current
    val authScope = rememberCoroutineScope()
    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route
    LaunchedEffect(sharedLink, currentRoute, loading, travel.busy) {
        if (sharedLink != null && currentRoute == Routes.HOME && !loading && !travel.busy) {
            navController.navigate(Routes.CREATE_TRIP) { launchSingleTop = true }
        }
        if (sharedLink != null && currentRoute == Routes.LOGIN) {
            message = "공유 링크를 받았어요. 로그인 후 여행에 추가할 수 있어요."
        }
    }


    if (sharedLink != null && currentRoute in setOf(Routes.TRIP_SCHEDULE, Routes.RESULT) &&
        !loading && !travel.busy) {
        AlertDialog(
            onDismissRequest = onSharedLinkConsumed,
            title = { Text("공유한 링크를 받았어요") },
            text = { Text("새 여행에 링크를 추가할 수 있어요. 현재 화면은 뒤로 가기로 돌아올 수 있어요.") },
            confirmButton = {
                TextButton(onClick = { navController.navigate(Routes.CREATE_TRIP) { launchSingleTop = true } }) {
                    Text("새 여행에 추가")
                }
            },
            dismissButton = { TextButton(onClick = onSharedLinkConsumed) { Text("취소") } }
        )
    }

    val onGoogleSignIn: () -> Unit = {
        if (!loading) {
            val hostActivity = activity
            if (hostActivity == null) {
                message = "Google 로그인 화면을 열 수 없어요. 앱을 다시 열어 주세요."
            } else {
                loading = true
                message = null
                authScope.launch {
                    try {
                        repository.loginWithGoogle(hostActivity)
                        travel.clear()
                        selectedTripId = null
                        authViewModel.onPasswordChange("")
                        authViewModel.onSignUpPasswordChange("")
                        authViewModel.onAgreementChange(false)
                        navController.navigate(Routes.HOME) {
                            popUpTo(navController.graph.id) { inclusive = false }
                            launchSingleTop = true
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (exception: Exception) {
                        message = exception.message ?: "Google 로그인에 실패했어요."
                    } finally {
                        loading = false
                    }
                }
            }
        }
    }

    // 인증 요청 처리 중에는 뒤로 이동하지 않음
    BackHandler(enabled = loading || travel.busy) {}

    if (travel.busy || loading) {
        Dialog(onDismissRequest = {}) { CircularProgressIndicator() }
    }
    travel.error?.let { error ->
        AlertDialog(
            onDismissRequest = travel::dismissError,
            title = { Text("요청을 완료하지 못했어요") },
            text = { Text(error) },
            confirmButton = {
                TextButton(onClick = travel::dismissError) { Text("확인") }
            }
        )
    }

    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        composable(Routes.LOGIN) {
            LoginScreen(
                uiState = authViewModel.loginUiState,
                isLoading = loading,
                message = message,

                onEmailChange = {
                    message = null
                    authViewModel.onEmailChange(it)
                },

                onPasswordChange = {
                    message = null
                    authViewModel.onPasswordChange(it)
                },

                onLoginClick = {
                    if (!loading) {
                        message = null
                        authViewModel.validateLogin()

                        val state = authViewModel.loginUiState

                        if (state.isInputValid) {
                            loading = true

                            repository.login(
                                email = state.email.trim(),
                                password = state.password,
                                onSuccess = {
                                    loading = false
                                    authViewModel.onPasswordChange("")

                                    navController.navigate(Routes.HOME) {
                                        popUpTo(Routes.LOGIN) {
                                            inclusive = true
                                        }
                                        launchSingleTop = true
                                    }
                                },
                                onError = {
                                    loading = false
                                    message = it
                                }
                            )
                        }
                    }
                },

                onSignUpClick = {
                    message = null

                    navController.navigate(Routes.SIGN_UP) {
                        launchSingleTop = true
                    }
                },

                onGoogleLoginClick = onGoogleSignIn
            )
        }

        composable(Routes.SIGN_UP) {
            SignUpScreen(
                uiState = authViewModel.signUpUiState,
                isLoading = loading,
                message = message,

                onEmailChange = {
                    message = null
                    authViewModel.onSignUpEmailChange(it)
                },

                onPasswordChange = {
                    message = null
                    authViewModel.onSignUpPasswordChange(it)
                },

                onAgreementChange = {
                    message = null
                    authViewModel.onAgreementChange(it)
                },

                onSignUpClick = {
                    if (!loading) {
                        message = null
                        authViewModel.validateSignUp()

                        val state = authViewModel.signUpUiState

                        if (state.isInputValid) {
                            if (state.password.length < 6) {
                                message = "비밀번호는 최소 6자 이상 입력해 주세요."
                            } else {
                                loading = true
                                val email = state.email.trim()

                                repository.signUp(
                                    username = email
                                        .substringBefore("@")
                                        .take(30),
                                    email = email,
                                    password = state.password,
                                    onSuccess = {
                                        loading = false

                                        // 가입한 이메일을 로그인 화면에 채움
                                        authViewModel.onEmailChange(email)
                                        authViewModel.onPasswordChange("")

                                        authViewModel.onSignUpEmailChange("")
                                        authViewModel.onSignUpPasswordChange("")
                                        authViewModel.onAgreementChange(false)

                                        message =
                                            "가입이 완료됐어요. 로그인해 주세요!"

                                        navController.popBackStack()
                                    },
                                    onError = {
                                        loading = false
                                        message = it
                                    }
                                )
                            }
                        }
                    }
                },

                onBackClick = {
                    if (!loading) {
                        message = null
                        authViewModel.onSignUpPasswordChange("")
                        navController.popBackStack()
                    }
                },

                onLoginClick = {
                    if (!loading) {
                        message = null
                        authViewModel.onSignUpPasswordChange("")
                        navController.popBackStack()
                    }
                },

                onGoogleSignUpClick = {
                    if (!authViewModel.signUpUiState.agreedToPersonalData) {
                        message = "개인정보 수집·이용에 동의해 주세요."
                    } else {
                        onGoogleSignIn()
                    }
                }
            )
        }

        composable(Routes.HOME) {
            DisposableEffect(Unit) {
                travel.watchTrips()
                onDispose { travel.stopWatching() }
            }
            HomeScreen(
                trips = travel.trips,
                onAddTripClick = { navController.navigate(Routes.CREATE_TRIP) },
                onTripClick = { id ->
                    travel.openTrip(id) { loaded ->
                        selectedTripId = loaded.id
                        navController.navigate(
                            if (loaded.needsScheduling) Routes.TRIP_SCHEDULE else Routes.RESULT
                        )
                    }
                },
                onDeleteTripClick = travel::deleteTrip,
                onLogoutClick = {
                    loading = true
                    travel.clear()
                    selectedTripId = null
                    repository.logout()
                    message = null
                    authViewModel.onEmailChange("")
                    authViewModel.onPasswordChange("")
                    authViewModel.onSignUpEmailChange("")
                    authViewModel.onSignUpPasswordChange("")
                    authViewModel.onAgreementChange(false)
                    authScope.launch {
                        try {
                            val cleared = repository.clearCredentialSession(context)
                            if (!cleared) {
                                message = "로그아웃됐어요. Google 로그인 시 계정을 다시 선택해 주세요."
                            }
                            navController.navigate(Routes.LOGIN) {
                                popUpTo(Routes.HOME) { inclusive = true }
                                launchSingleTop = true
                            }
                        } finally {
                            loading = false
                        }
                    }
                }
            )
        }
        composable(Routes.CREATE_TRIP) {
            TripInfoInputScreen(
                sharedLink = sharedLink,
                onSharedLinkConsumed = onSharedLinkConsumed,
                isLoading = travel.busy,
                onBackClick = { navController.popBackStack() },
                onAddUrlClick = { url, _ -> travel.parsePlaces(url) { _, _ -> } },
                importResult = travel.importResult,
                onImportConsumed = travel::consumeImportResult,
                onSearchPlaces = travel::searchPlaces,
                catalogSummary = travel.catalogSummary,
                onImportCatalog = { travel.importCatalog(it) },
                onConfirmPlacesClick = { draft ->
                    travel.createTrip(draft) {
                        selectedTripId = travel.trip?.id
                        navController.navigate(Routes.TRIP_SCHEDULE) {
                            popUpTo(Routes.CREATE_TRIP) { inclusive = true }
                        }
                    }
                }
            )
        }
        composable(Routes.TRIP_SCHEDULE) {
            val selected = travel.trip
            LaunchedEffect(selectedTripId) {
                val id = selectedTripId
                if (id == null) navController.popBackStack(Routes.HOME, false)
                else if (travel.trip?.id != id) travel.openTrip(id) {}
            }
            if (selected == null || selected.id != selectedTripId) {
                TripReloadActions(
                    onRetry = { selectedTripId?.let { travel.openTrip(it) {} } },
                    onHome = { navController.popBackStack(Routes.HOME, false) }
                )
            } else {
                TripScheduleScreen(
                    trip = selected,
                    onBackClick = { navController.popBackStack() },
                    onConfirmClick = { schedules ->
                        travel.saveSchedule(schedules) {
                            navController.navigate(Routes.RESULT) {
                                popUpTo(Routes.HOME) { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    }
                )
            }
        }
        composable(Routes.RESULT) {
            val selected = travel.trip
            LaunchedEffect(selectedTripId) {
                val id = selectedTripId
                if (id == null) navController.popBackStack(Routes.HOME, false)
                else if (travel.trip?.id != id) travel.openTrip(id) {}
            }
            if (selected == null || selected.id != selectedTripId) {
                TripReloadActions(
                    onRetry = { selectedTripId?.let { travel.openTrip(it) {} } },
                    onHome = { navController.popBackStack(Routes.HOME, false) }
                )
            } else {
                ResultScreen(
                    trip = selected,
                    onSaveMemo = travel::saveDailyMemo,
                    onBackClick = { navController.popBackStack(Routes.HOME, false) }
                )
            }
        }
    }
}

@Composable
private fun TripReloadActions(onRetry: () -> Unit, onHome: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("여행 정보를 다시 불러올 수 있어요.")
        TextButton(onClick = onRetry) { Text("다시 불러오기") }
        TextButton(onClick = onHome) { Text("내 여행으로 돌아가기") }
    }
}
