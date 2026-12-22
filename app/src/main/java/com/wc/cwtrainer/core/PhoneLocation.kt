package com.wc.cwtrainer.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** 手机自身定位（GPS / 网络定位），作为 APRS 默认位置来源 */
object PhoneLocation {

    fun hasPermission(ctx: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    fun lastKnown(ctx: Context): Pair<Double, Double>? {
        if (!hasPermission(ctx)) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var best: Location? = null
        for (p in providers) {
            val loc = try { lm.getLastKnownLocation(p) } catch (e: Exception) { null }
            if (loc != null && (best == null || loc.time > best.time)) best = loc
        }
        return best?.let { it.latitude to it.longitude }
    }

    @SuppressLint("MissingPermission")
    suspend fun current(ctx: Context): Pair<Double, Double>? {
        if (!hasPermission(ctx)) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = ArrayList<String>()
        if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) providers.add(LocationManager.GPS_PROVIDER)
        if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) providers.add(LocationManager.NETWORK_PROVIDER)
        if (providers.isNotEmpty()) {
            val fresh = requestFresh(lm, providers)
            if (fresh != null) return fresh
        }
        // 无法获取实时定位时退回最近一次位置
        return lastKnown(ctx)
    }

    /** 优先等待高精度实时定位（GPS 优先），超时后返回期间收到的最佳结果 */
    @SuppressLint("MissingPermission")
    private suspend fun requestFresh(lm: LocationManager, providers: List<String>): Pair<Double, Double>? {
        var bestSeen: Location? = null
        val fresh = withTimeoutOrNull(9000) {
            suspendCancellableCoroutine { cont ->
                var best: Location? = null
                var finished = false
                lateinit var listener: LocationListener
                fun finish() {
                    if (finished) return
                    finished = true
                    try { lm.removeUpdates(listener) } catch (e: Exception) { /* ignore */ }
                    if (cont.isActive) cont.resume(best?.let { it.latitude to it.longitude })
                }
                listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        val cur = best
                        val better = cur == null ||
                            location.accuracy < cur.accuracy ||
                            (location.provider == LocationManager.GPS_PROVIDER &&
                                cur.provider != LocationManager.GPS_PROVIDER)
                        if (better) {
                            best = location
                            bestSeen = location
                        }
                        // 精度达到 50 米内即可返回，避免一直等待
                        if (location.accuracy <= 50f) finish()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) { /* ignore */ }

                    override fun onProviderEnabled(provider: String) { /* ignore */ }

                    override fun onProviderDisabled(provider: String) { /* ignore */ }
                }
                try {
                    for (p in providers) {
                        lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper())
                    }
                    cont.invokeOnCancellation {
                        try { lm.removeUpdates(listener) } catch (e: Exception) { /* ignore */ }
                    }
                } catch (e: Exception) {
                    finish()
                }
            }
        }
        if (fresh != null) return fresh
        return bestSeen?.let { it.latitude to it.longitude }
    }
}
