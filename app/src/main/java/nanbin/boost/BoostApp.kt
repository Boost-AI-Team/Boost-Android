package nanbin.boost

import android.app.Application
import androidx.work.Configuration
import androidx.work.WorkManager
import nanbin.boost.data.AppContainer

class BoostApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()
}
