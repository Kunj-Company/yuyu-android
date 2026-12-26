package com.twilighty.yuyu.push

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.twilighty.yuyu.BuildConfig

/**
 * Firebase for push notifications, set up by hand from the build's settings
 * (`YUYU_FIREBASE_*`, see README "Push notifications") instead of a
 * google-services.json, so builds without a Firebase project work exactly as
 * before. FCM auto-init is off in the manifest; [FirebasePushTokenSource]
 * turns it on only while a signed-in session is registered.
 */
object FirebasePush {
    /** True when the build carries all four Firebase settings. */
    val isConfigured: Boolean
        get() = listOf(
            BuildConfig.FIREBASE_PROJECT_ID,
            BuildConfig.FIREBASE_APP_ID,
            BuildConfig.FIREBASE_API_KEY,
            BuildConfig.FIREBASE_SENDER_ID,
        ).all { it.isNotBlank() }

    @Volatile
    var isInitialized: Boolean = false
        private set

    /** Call once from `Application.onCreate`. Does nothing without settings; never throws. */
    fun initialize(context: Context) {
        if (!isConfigured || isInitialized) return
        isInitialized = try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                val options = FirebaseOptions.Builder()
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                    .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                    .setApiKey(BuildConfig.FIREBASE_API_KEY)
                    .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                    .build()
                FirebaseApp.initializeApp(context, options)
            }
            true
        } catch (e: RuntimeException) {
            // A bad setting must never stop the app from starting: it just has no notifications.
            Log.w(TAG, "Firebase could not be set up; push notifications are off", e)
            false
        }
    }

    private const val TAG = "YuyuPush"
}
