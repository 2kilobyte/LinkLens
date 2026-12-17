package app.linklens.android

import android.app.Application

class LinkLensApp : Application() {
    override fun onCreate() {
        super.onCreate()
        StreamController.init(this)
    }
}
