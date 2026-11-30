package com.woodearth.downloader.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/**
 * 只负责回答一件事：现在默认网络是不是 Wi-Fi。
 *
 * 判断放在这里而不是散在各处，是因为「是不是 Wi-Fi」有三个坑：
 * VPN 会叠加、Wi-Fi 没外网也算连着、双卡切换频率很高。
 * 用默认网络的传输类型来判，比读 NetworkInfo 靠谱。
 */
object NetworkGuard {

    private var manager: ConnectivityManager? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var lastWifi: Boolean? = null

    fun isWifi(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    /** 监听默认网络变化。[onChange] 只在「Wi-Fi / 非 Wi-Fi」翻转时回调，避免频繁打扰。 */
    fun start(context: Context, onChange: (Boolean) -> Unit) {
        if (callback != null) return
        val cm = runCatching {
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        }.getOrNull() ?: return
        manager = cm
        lastWifi = isWifi(context)

        val cb = object : ConnectivityManager.NetworkCallback() {
            private fun report(network: Network?) {
                val caps = network?.let { cm.getNetworkCapabilities(it) }
                val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                if (lastWifi == wifi) return
                lastWifi = wifi
                onChange(wifi)
            }

            override fun onAvailable(network: Network) = report(network)
            override fun onLost(network: Network) = report(null)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                report(network)
            }
        }
        runCatching {
            cm.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build(),
                cb
            )
            callback = cb
        }
    }

    fun stop() {
        val cm = manager ?: return
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        manager = null
        lastWifi = null
    }
}
