package com.example.afrina

import android.app.Application
import com.example.afrina.core.di.AfrinaContainer

class AfrinaApp : Application() {
    lateinit var container: AfrinaContainer
        private set

    override fun onCreate() {
        super.onCreate()
        try {
            if (com.google.firebase.FirebaseApp.getApps(this).isEmpty()) {
                com.google.firebase.FirebaseApp.initializeApp(this)
            }
        } catch (e: Exception) {
            android.util.Log.e("AfrinaApp", "Failed to initialize FirebaseApp", e)
        }
        container = AfrinaContainer(this)
    }
}
