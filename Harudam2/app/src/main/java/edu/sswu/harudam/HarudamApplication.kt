package edu.sswu.harudam

import android.app.Application
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings

class HarudamApplication : Application() {
    companion object {
        lateinit var instance: HarudamApplication
            private set
    }
    val travelStore by lazy { edu.sswu.harudam.local.LocalTravelStore.open(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this

        if (BuildConfig.DEBUG && BuildConfig.USE_FIREBASE_EMULATORS) {
            val host = BuildConfig.FIREBASE_EMULATOR_HOST

            FirebaseAuth.getInstance().useEmulator(host, 9099)

            FirebaseFirestore.getInstance().apply {
                firestoreSettings = FirebaseFirestoreSettings.Builder()
                    .setPersistenceEnabled(false)
                    .build()
                useEmulator(host, 8080)
            }

        }
    }
}
