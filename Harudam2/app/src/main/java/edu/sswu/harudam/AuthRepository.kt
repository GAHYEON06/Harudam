package edu.sswu.harudam

import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AuthRepository {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseFirestore.getInstance()
    private var authGeneration = 0

    fun signUp(
        username: String,
        email: String,
        password: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        authGeneration += 1
        auth.createUserWithEmailAndPassword(email, password)
            .addOnSuccessListener { result ->
                val user = result.user

                if (user == null) {
                    onError("가입 결과를 확인하지 못했어요. 다시 로그인해 주세요.")
                    return@addOnSuccessListener
                }

                val profile = UserProfileChangeRequest.Builder()
                    .setDisplayName(username)
                    .build()

                user.updateProfile(profile)
                    .addOnSuccessListener {
                        ensureProfile(
                            user = user,
                            onSuccess = {
                                auth.signOut()
                                onSuccess()
                            },
                            onError = {
                                auth.signOut()
                                onError(
                                    "계정은 만들어졌지만 정보 저장에 실패했어요. " +
                                            "로그인하면 다시 저장을 시도해요."
                                )
                            }
                        )
                    }
                    .addOnFailureListener {
                        auth.signOut()
                        onError(
                            "계정은 만들어졌지만 이름 저장에 실패했어요. " +
                                    "로그인 후 사용자 정보 저장을 다시 시도해 주세요."
                        )
                    }
            }
            .addOnFailureListener { onError(errorMessage(it)) }
    }

    fun login(
        email: String,
        password: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        authGeneration += 1
        auth.signInWithEmailAndPassword(email, password)
            .addOnSuccessListener { result ->
                val user = result.user

                if (user == null) {
                    onError("로그인 결과를 확인하지 못했어요.")
                    return@addOnSuccessListener
                }

                ensureProfile(
                    user = user,
                    onSuccess = onSuccess,
                    onError = {
                        auth.signOut()
                        onError(
                            "사용자 정보를 불러오거나 저장하지 못했어요. " +
                                    "인터넷과 Firestore 규칙을 확인해 주세요."
                        )
                    }
                )
            }
            .addOnFailureListener { onError(errorMessage(it)) }
    }

    /** Called only after the user taps the existing Google button. */
    suspend fun loginWithGoogle(activity: Activity) {
        val attempt = ++authGeneration
        var signInTask: Task<AuthResult>? = null
        var signedInUser: FirebaseUser? = null

        try {
            // The Google Services plugin generates this resource only for a configured web client.
            val resourceId = activity.resources.getIdentifier(
                "default_web_client_id", "string", activity.packageName
            )
            check(resourceId != 0) {
                "Google 로그인 설정이 없어요. Google 제공자를 설정한 뒤 " +
                    "새 google-services.json을 받아 주세요."
            }
            val webClientId = activity.getString(resourceId).trim()
            check(webClientId.endsWith(".apps.googleusercontent.com")) {
                "Google 웹 클라이언트 설정을 확인해 주세요."
            }

            val option = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            val manager = CredentialManager.create(activity)
            val result = try {
                manager.getCredential(context = activity, request = request)
            } catch (exception: NoCredentialException) {
                android.util.Log.w("HarudamAuth", "Google button flow returned no credential; trying account chooser")
                val fallback = GetGoogleIdOption.Builder()
                    .setServerClientId(webClientId)
                    .setFilterByAuthorizedAccounts(false)
                    .setAutoSelectEnabled(false)
                    .build()
                manager.getCredential(
                    context = activity,
                    request = GetCredentialRequest.Builder()
                        .addCredentialOption(fallback)
                        .build()
                )
            }

            check(attempt == authGeneration) { "로그인 요청이 변경됐어요. 다시 시도해 주세요." }
            val credential = result.credential
            check(
                credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) { "Google 로그인 응답을 확인하지 못했어요." }

            val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
            android.util.Log.i("HarudamAuth", "Google ID token received; starting Firebase authentication")
            signInTask = auth.signInWithCredential(
                GoogleAuthProvider.getCredential(googleCredential.idToken, null)
            )
            val user = checkNotNull(signInTask.await().user) {
                "Google 로그인 결과를 확인하지 못했어요."
            }
            signedInUser = user
            android.util.Log.i("HarudamAuth", "Firebase authentication succeeded; ensuring user profile")
            check(attempt == authGeneration && auth.currentUser?.uid == user.uid) {
                "로그인 계정이 변경됐어요. 다시 시도해 주세요."
            }

            // Reuse the same profile transaction as email sign-in and registration.
            suspendCancellableCoroutine<Unit> { continuation ->
                ensureProfile(
                    user = user,
                    onSuccess = {
                        if (continuation.isActive) continuation.resume(Unit)
                    },
                    onError = { error ->
                        android.util.Log.w("HarudamAuth", "Profile transaction failed: "+ error.javaClass.simpleName + " / " + (error as? com.google.firebase.firestore.FirebaseFirestoreException)?.code)
                        if (continuation.isActive) continuation.resumeWithException(
                            IllegalStateException(
                                "사용자 정보를 저장하지 못했어요. Firestore 연결을 확인해 주세요."
                            )
                        )
                    }
                )
            }
            check(attempt == authGeneration && auth.currentUser?.uid == user.uid) {
                "로그인 계정이 변경됐어요. 다시 시도해 주세요."
            }
        } catch (cancelled: CancellationException) {
            // await cancellation does not cancel a Firebase sign-in Task. Clean up late success.
            signInTask?.addOnSuccessListener { result ->
                if (attempt == authGeneration && auth.currentUser?.uid == result.user?.uid) {
                    auth.signOut()
                }
            }
            throw cancelled
        } catch (exception: Exception) {
            // Log only exception type and status, never credentials or account data.
            android.util.Log.w("HarudamAuth", "Google authentication failed: " +
                exception.javaClass.simpleName + " / " +
                ((exception as? FirebaseAuthException)?.errorCode
                    ?: (exception as? androidx.credentials.exceptions.GetCredentialException)?.type
                    ?: "unknown"))
            if (signedInUser != null && attempt == authGeneration &&
                auth.currentUser?.uid == signedInUser.uid
            ) {
                auth.signOut()
            }
            throw IllegalStateException(googleErrorMessage(exception))
        }
    }

    suspend fun clearCredentialSession(context: Context): Boolean = try {
        CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Firebase sign-out already succeeded; provider cleanup must not leave the app signed in.
        false
    }

    private fun googleErrorMessage(exception: Exception): String = when (exception) {
        is GetCredentialCancellationException -> "Google 인증이 완료되지 않았어요. 다시 시도해 주세요. 계속 실패하면 앱 서명 및 Google 계정 설정을 확인해 주세요."
        is NoCredentialException -> "사용할 Google 계정이 없어요. 기기에 계정을 추가해 주세요."
        is GetCredentialProviderConfigurationException,
        is GetCredentialUnsupportedException ->
            "Google Play 서비스와 Google 로그인 설정을 확인해 주세요."
        is GoogleIdTokenParsingException -> "Google 로그인 응답을 읽지 못했어요. 다시 시도해 주세요."
        is FirebaseNetworkException -> "인터넷 연결을 확인해 주세요."
        is FirebaseAuthException -> when (exception.errorCode) {
            "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL",
            "ERROR_EMAIL_ALREADY_IN_USE" ->
                "이미 다른 방법으로 가입한 이메일이에요. 기존 방법으로 로그인해 주세요."
            "ERROR_OPERATION_NOT_ALLOWED" -> "Firebase에서 Google 로그인을 사용 설정해 주세요."
            "ERROR_USER_DISABLED" -> "사용 중지된 계정이에요. 관리자에게 문의해 주세요."
            else -> "Google 인증에 실패했어요. OAuth 클라이언트와 앱 서명 설정을 확인해 주세요."
        }
        is IllegalStateException -> exception.message ?: "Google 로그인 설정을 확인해 주세요."
        else -> "Google 로그인에 실패했어요. 연결과 Google 계정 설정을 확인해 주세요."
    }

    private fun ensureProfile(
        user: FirebaseUser,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        val ref = db.collection("users").document(user.uid)

        db.runTransaction { transaction ->
            val snapshot = transaction.get(ref)

            if (!snapshot.exists()) {
                val name = user.displayName
                    ?.takeIf { it.isNotBlank() }
                    ?: user.email?.substringBefore("@")
                    ?: "여행자"

                transaction.set(
                    ref,
                    mapOf(
                        "username" to name.take(30),
                        "email" to user.email.orEmpty(),
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            true
        }
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener { onError(it) }
    }

    fun logout() {
        authGeneration += 1
        auth.signOut()
    }
    fun isLoggedIn(): Boolean = auth.currentUser != null

    private fun errorMessage(error: Exception): String =
        when (error) {
            is FirebaseAuthUserCollisionException ->
                "이미 가입된 이메일이에요. 로그인해 주세요."

            is FirebaseAuthWeakPasswordException ->
                "비밀번호가 설정된 보안 조건을 충족하지 않아요."

            is FirebaseAuthInvalidCredentialsException,
            is FirebaseAuthInvalidUserException ->
                "이메일과 비밀번호를 확인해 주세요."

            is FirebaseNetworkException ->
                "인터넷 연결을 확인해 주세요."

            else ->
                "요청을 처리하지 못했어요. Firebase 설정을 확인해 주세요."
        }
}
