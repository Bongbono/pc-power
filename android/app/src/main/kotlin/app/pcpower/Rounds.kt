package app.pcpower

import android.content.Context
import app.pcpower.core.Circle
import app.pcpower.core.Refused
import java.io.IOException
import java.util.concurrent.Executors
import org.json.JSONException

/** 들고 다니는 폰이 앱을 열 때마다 뒤에서 하는 일. 연결된 PC들이 서로를 알게 한다. */
object Rounds {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var at = 0L

    /** now가 거짓이면 1분에 한 번만 한다. */
    fun start(context: Context, now: Boolean = false) {
        val app = context.applicationContext; val store = Store(app)
        if (store.role != Role.CARRY || !now && System.currentTimeMillis() - at < 60_000) return
        at = System.currentTimeMillis()
        worker.execute {
            for (id in store.fresh) settle(app, store, id)
            for (l in store.links) quietly { Net.remote(app, store, l.id).status(true) } // 이름과 주소가 바뀌었을 수 있다.
            quietly { circle(app, store).sync() }
        }
    }

    private fun circle(context: Context, store: Store) =
        Circle(store.peerSecret, store.phoneId, { store.links }, { Net.remote(context, store, it) }, { store.sent }, { store.sent = it }, { store.myAis })

    /** 방금 연결한 PC를 같은 집의 집에 두는 폰과 이어 주고, 예전 폰을 대신하는 것이면 그 폰의 PC들을 이어받는다. */
    @Synchronized fun settle(context: Context, store: Store, id: String) {
        val r = Net.remote(context, store, id)
        try {
            if (store.link(id) != null) {
                r.direct() ?: return
                if (!Circle.knows(store.link(id)?.version.orEmpty())) { store.fresh -= id; return }
                val gifts = r.gifts().filter { store.link(it.id) == null }
                gifts.forEach(store::add)
                if (gifts.isNotEmpty()) quietly { Ais.homes(context, store).forEach { it.inherit() } }
                val link = store.link(id)
                if (link != null && link.relayId.isEmpty() && circle(context, store).adopt(link)) r.direct()
            }
            store.fresh -= id
        } catch (e: IOException) { } catch (e: Refused) { } catch (e: JSONException) { }
    }

    private fun quietly(work: () -> Unit) { try { work() } catch (e: IOException) { } catch (e: Refused) { } catch (e: JSONException) { } }
}
