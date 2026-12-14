package com.hakai.music.data.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** A build published on GitHub Releases that this install could update to. */
data class AppRelease(
    val versionCode: Int,
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
    /** Lower-case hex, when GitHub published one for the file. */
    val sha256: String?,
)

/**
 * Reads the answer of `GET /repos/{owner}/{repo}/releases/latest`.
 *
 * The tag carries the version: `v1.0.42` is version code 42, the same number the build counted
 * from git. A release holds one APK per build type, named `…-debug.apk` or `…-release.apk`,
 * because the two are different apps to Android and one cannot update the other. A release with
 * no file for [buildType], or a tag that is not a version, is not an update.
 */
fun parseLatestRelease(body: String, buildType: String, json: Json = Json): AppRelease? {
    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    if (root.bool("draft") || root.bool("prerelease")) return null
    val tag = TAG.matchEntire(root.string("tag_name").orEmpty()) ?: return null
    val versionName = tag.groupValues[1]
    val versionCode = tag.groupValues[2].toIntOrNull() ?: return null

    val assets = root["assets"] as? JsonArray ?: return null
    val apk = assets.mapNotNull { it as? JsonObject }.firstOrNull { asset ->
        asset.string("name")?.endsWith("-$buildType.apk", ignoreCase = true) == true
    } ?: return null
    val url = apk.string("browser_download_url") ?: return null

    return AppRelease(
        versionCode = versionCode,
        versionName = versionName,
        notes = root.string("body").orEmpty().trim(),
        apkUrl = url,
        sizeBytes = apk["size"]?.jsonPrimitive?.longOrNull ?: 0L,
        sha256 = apk.string("digest")
            ?.takeIf { it.startsWith("sha256:") }
            ?.removePrefix("sha256:")
            ?.lowercase(),
    )
}

/** `v1.0.42` → name `1.0.42`, code `42`. */
private val TAG = Regex("""v?((?:\d+\.)*(\d+))""")

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.bool(key: String): Boolean = string(key) == "true"
