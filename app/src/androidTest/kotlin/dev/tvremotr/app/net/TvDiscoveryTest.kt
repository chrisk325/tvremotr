package dev.tvremotr.app.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Advertises a TV from this device and expects to find it. Needs a network connection. */
@RunWith(AndroidJUnit4::class)
class TvDiscoveryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun findsAdvertisedTv() {
        val nsd = context.getSystemService(NsdManager::class.java)
        val service = NsdServiceInfo().apply {
            serviceName = "Test TV"
            serviceType = "_androidtvremote2._tcp"
            port = 6466
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            val found = runBlocking {
                withTimeout(30_000) { TvDiscovery(context).tvs().first { it.isNotEmpty() } }
            }
            val tv = found.single { it.name.startsWith("Test TV") }
            assertTrue("has an address", tv.host.isNotEmpty())
        } finally {
            nsd.unregisterService(listener)
        }
    }
}
