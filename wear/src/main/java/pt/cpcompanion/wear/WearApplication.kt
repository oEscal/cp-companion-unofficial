package pt.cpcompanion.wear

import android.app.Application

class WearApplication : Application() {
    val repository by lazy { WearRepository(this) }
}
