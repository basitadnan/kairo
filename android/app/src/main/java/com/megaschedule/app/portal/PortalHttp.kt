package com.megaschedule.app.portal

import com.megaschedule.app.portal.core.Classifier
import com.megaschedule.app.portal.core.PortalPolicy
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class Fetched {
    data class Ok(val status: Int, val finalUrl: String, val body: String) : Fetched()
    object Expired : Fetched()
    object Cloudflare : Fetched()
    object NetworkDown : Fetched()
    object ServerError : Fetched()
    object NoCourseSelected : Fetched()
    data class Blocked(val detail: String) : Fetched()
}

/**
 * The one HTTP client for the portal. GET only; the requested path must be in
 * [PortalPolicy]'s exact allowlist. Redirects are followed manually and only to
 * same-host allowlisted targets; we never follow arbitrary links found in HTML.
 */
class PortalHttp(private val cookieHeader: String) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    fun get(path: String): Fetched {
        if (!PortalPolicy.isAllowedRequestPath(path)) return Fetched.Blocked("path not in allowlist")
        val originalIsCourses = path == "/Courses"
        var url = PortalPolicy.BASE_URL + path
        for (hop in 0..5) {
            val request = Request.Builder()
                .url(url)
                .header("Cookie", cookieHeader)
                .header("Accept", "text/html,application/xhtml+xml")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
                )
                .get()
                .build()
            var nextUrl: String? = null
            try {
                client.newCall(request).execute().use { resp ->
                    val code = resp.code
                    if (code in 300..399) {
                        val location = resp.header("Location")
                            ?: return Fetched.Blocked("redirect without location")
                        val resolved = resp.request.url.resolve(location)
                            ?: return Fetched.Blocked("bad redirect target")
                        if (resolved.scheme != "https" || resolved.host != PortalPolicy.HOST) {
                            return Fetched.Blocked("redirect off portal host")
                        }
                        val target = resolved.encodedPath
                        if (PortalPolicy.isLoginPath(target)) return Fetched.Expired
                        if (PortalPolicy.isAnnouncementsPath(target)) {
                            return Fetched.Ok(code, resolved.toString(), "")
                        }
                        if (PortalPolicy.isCourseListPath(target)) {
                            if (!originalIsCourses) return Fetched.NoCourseSelected
                            nextUrl = resolved.toString()
                        } else if (PortalPolicy.isAllowedRequestPath(target) || PortalPolicy.isAllowedFollowPath(target)) {
                            nextUrl = resolved.toString()
                        } else {
                            return Fetched.Blocked("redirect target not allowed")
                        }
                    } else {
                        val body = resp.body?.string() ?: ""
                        if (Classifier.isCloudflare(code, body)) return Fetched.Cloudflare
                        if (code >= 500) return Fetched.ServerError
                        return Fetched.Ok(code, resp.request.url.toString(), body)
                    }
                }
            } catch (e: IOException) {
                return Fetched.NetworkDown
            } catch (e: SecurityException) {
                return Fetched.Blocked("blocked by security policy")
            }
            url = nextUrl ?: return Fetched.Blocked("redirect without target")
        }
        return Fetched.Blocked("too many redirects")
    }
}
