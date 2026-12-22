package com.llamatik.app.feature.deeplink

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The platform files that make `https://www.llamatik.com/open_from_hf` open the app cannot be run from a unit
 * test, but they can be checked against each other: a typo in a host, a path or an identifier silently
 * breaks verification and only shows on a device. This reads the real files of the repository.
 *
 * It proves the configuration is consistent. It does not prove that Android or iOS verified the domain, which
 * only happens on a device with the deployed files (see docs/HUGGING_FACE_DEEP_LINKS.md).
 */
class DeepLinkConfigurationTest {

    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").exists() }

    private fun read(path: String) = File(root, path).also { assertTrue(it.exists(), "$path is missing") }.readText()

    @Test
    fun `the android manifest verifies the canonical https link and keeps the custom scheme`() {
        val manifest = read("composeApp/src/androidMain/AndroidManifest.xml")
        val filters = Regex("""<intent-filter\b[^>]*>.*?</intent-filter>""", RegexOption.DOT_MATCHES_ALL).findAll(manifest).map { it.value }.toList()

        val web = filters.single { "android:scheme=\"https\"" in it }
        assertTrue("android:autoVerify=\"true\"" in web, "the https filter must auto-verify")
        assertTrue("android.intent.action.VIEW" in web && "android.intent.category.DEFAULT" in web && "android.intent.category.BROWSABLE" in web)
        assertTrue("android:host=\"${HuggingFaceLink.WEB_HOST}\"" in web)
        assertTrue("android:path=\"${HuggingFaceLink.WEB_PATH}\"" in web)
        // One host and one path: nothing broader than the contract.
        assertEquals(1, Regex("android:host=").findAll(web).count())
        assertTrue("pathPrefix" !in web && "pathPattern" !in web)

        val custom = filters.single { "android:scheme=\"${HuggingFaceLink.SCHEME}\"" in it }
        assertTrue("android:host=\"${HuggingFaceLink.ROUTE}\"" in custom)
        assertTrue("autoVerify" !in custom, "a custom scheme cannot be verified")

        val main = manifest.substringAfter("android:name=\".MainActivity\"").substringBefore("</activity>")
        assertTrue("android:launchMode=\"singleTask\"" in main, "a link must reach the running activity")
    }

    @Test
    fun `the android applicationId is the package in assetlinks`() {
        val gradle = read("composeApp/build.gradle.kts")
        val applicationId = Regex("""applicationId = "([^"]+)"""").find(gradle)!!.groupValues[1]

        val links = Json.parseToJsonElement(read("homepage/static/.well-known/assetlinks.json")).jsonArray
        val targets = links.map { it.jsonObject["target"]!!.jsonObject }
        assertEquals(listOf(applicationId), targets.map { it["package_name"]!!.jsonPrimitive.content })
        assertEquals("android_app", targets.single()["namespace"]!!.jsonPrimitive.content)
        assertTrue(
            links.single().jsonObject["relation"]!!.jsonArray.map { it.jsonPrimitive.content }.contains("delegate_permission/common.handle_all_urls"),
        )
        // Fingerprints are never invented: each one that is listed must be a real-looking SHA-256.
        (targets.single()["sha256_cert_fingerprints"] as JsonArray).forEach {
            assertTrue(Regex("""([0-9A-F]{2}:){31}[0-9A-F]{2}""").matches(it.jsonPrimitive.content), it.toString())
        }
    }

    @Test
    fun `the ios entitlements, the team and the bundle id match the apple association file`() {
        val project = read("iosApp/Llamatik.xcodeproj/project.pbxproj")
        val bundleIds = Regex("""PRODUCT_BUNDLE_IDENTIFIER = ([\w.]+);""").findAll(project).map { it.groupValues[1] }.toSet()
        val teams = Regex("""DEVELOPMENT_TEAM = (\w+);""").findAll(project).map { it.groupValues[1] }.toSet()
        assertEquals(1, bundleIds.size)
        assertEquals(1, teams.size)

        val association = Json.parseToJsonElement(read("homepage/static/.well-known/apple-app-site-association")).jsonObject
        val details = association["applinks"]!!.jsonObject["details"]!!.jsonArray.single().jsonObject
        assertEquals(listOf("${teams.single()}.${bundleIds.single()}"), details["appIDs"]!!.jsonArray.map { it.jsonPrimitive.content })
        val components = details["components"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf(HuggingFaceLink.WEB_PATH), components.map { it["/"]!!.jsonPrimitive.content })

        // Both build configurations carry the Associated Domains entitlement for exactly the canonical host.
        val entitlementFiles = Regex("""CODE_SIGN_ENTITLEMENTS = ([\w.]+);""").findAll(project).map { it.groupValues[1] }.toList()
        assertEquals(2, entitlementFiles.size, "Debug and Release must both set entitlements")
        entitlementFiles.forEach { file ->
            val plist = read("iosApp/$file")
            assertTrue("com.apple.developer.associated-domains" in plist, file)
            assertTrue("<string>applinks:${HuggingFaceLink.WEB_HOST}</string>" in plist, file)
            assertEquals(1, Regex("<string>applinks:").findAll(plist).count(), "only the canonical host in $file")
        }
    }

    @Test
    fun `ios keeps the custom scheme and forwards both kinds of link to the shared code`() {
        val plist = read("iosApp/iosApp/Info.plist")
        assertTrue("<string>${HuggingFaceLink.SCHEME}</string>" in plist)
        val app = read("iosApp/iosApp/iOSApp.swift")
        assertTrue(".onOpenURL" in app && ".onContinueUserActivity(NSUserActivityTypeBrowsingWeb)" in app)
        assertEquals(2, Regex("IncomingLinks\\.shared\\.handle\\(rawLink:").findAll(app).count())
    }

    @Test
    fun `the website serves the landing page for the exact path and both association files from the root`() {
        val layout = read("homepage/layouts/openhf/single.html")
        assertTrue("ohfOpen" in layout && "ohfModel" in layout)
        // Nothing redirects by itself: the page has no meta refresh and no script that sets location.
        val script = read("homepage/static/js/open-from-hf.js")
        assertTrue("location.href =" !in script && "location.replace" !in script && "location.assign" !in script && "window.open" !in script)
        assertTrue("innerHTML" !in script && "document.write" !in script, "text is set with textContent only")
        assertTrue("http-equiv=\"refresh\"" !in read("homepage/layouts/openhf/baseof.html"))
        assertTrue(File(root, "homepage/content/en/open_from_hf.md").readText().contains("url: \"/open_from_hf.html\""))
    }

    @Test
    fun `the json files parse as objects or arrays`() {
        assertTrue(Json.parseToJsonElement(read("homepage/static/.well-known/assetlinks.json")) is JsonArray)
        assertTrue(Json.parseToJsonElement(read("homepage/static/.well-known/apple-app-site-association")) is JsonObject)
    }
}
