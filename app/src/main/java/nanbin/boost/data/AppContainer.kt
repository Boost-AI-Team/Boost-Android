package nanbin.boost.data

import android.content.Context
import nanbin.boost.net.BoostClient
import nanbin.boost.net.BoostHttp
import nanbin.boost.security.HubRecord
import nanbin.boost.security.SecureStore

/** Manual dependency graph, kept small and explicit. */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val secureStore: SecureStore = SecureStore(appContext)
    val eventsStore: EventsStore = EventsStore(appContext)
    val transferStore: TransferStore = TransferStore(appContext)
    val settingsStore: SettingsStore = SettingsStore(appContext)

    fun httpFor(record: HubRecord): BoostHttp =
        BoostHttp(record.scheme + "://" + record.host + ":" + record.port)

    fun clientFor(record: HubRecord): BoostClient =
        BoostClient(httpFor(record), record.token)

    fun clientForHub(hubId: String): BoostClient? {
        val record = secureStore.hub(hubId) ?: return null
        return clientFor(record)
    }
}
