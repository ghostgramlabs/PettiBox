package com.ghostgramlabs.pettibox.util

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import java.util.Locale

/**
 * "Open with" for saved links and files, with a remembered choice.
 *
 * Links are remembered per website (reddit.com → the Reddit app), files per
 * type (application/pdf → a PDF reader). Choices live on this phone only —
 * an app picked here may not be installed on another device, so they are
 * deliberately left out of backups and sync.
 *
 * Seeing which apps can open a link needs the `<queries>` block in the
 * manifest; without it Android only reveals browsers and we fall back to a
 * plain ACTION_VIEW, which is the old behaviour.
 */
object OpenWith {

    private const val PREFS = "open_with"
    private const val LABEL_SUFFIX = "#label"
    private const val LINK_PREFIX = "link:"
    private const val TYPE_PREFIX = "type:"

    /** An app that can open the intent. */
    data class Target(val component: ComponentName, val label: String, val icon: Drawable?)

    /** A saved choice, for the Settings list. */
    data class Remembered(val key: String, val appLabel: String) {
        val isLink: Boolean get() = key.startsWith(LINK_PREFIX)
        /** The website ("reddit.com") or the file type ("application/pdf"). */
        val subject: String get() = key.substringAfter(':')
    }

    /** What the picker sheet needs: the intent to fire and who can take it. */
    data class Request(
        val intent: Intent,
        /** Where the choice is remembered, or null when it can't be (no host). */
        val key: String?,
        val targets: List<Target>
    ) {
        val isLink: Boolean get() = key?.startsWith(LINK_PREFIX) ?: (intent.type == null)
        val subject: String? get() = key?.substringAfter(':')
    }

    sealed interface Outcome {
        /** Launched (remembered app, the only app, or the system default). */
        data object Opened : Outcome
        /** Nothing on this phone can open it. */
        data object NoApp : Outcome
        /** More than one real choice and none remembered: show the sheet. */
        data class Ask(val request: Request) : Outcome
    }

    // ---- Links -------------------------------------------------------------

    fun linkIntent(url: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)

    /** "https://www.reddit.com/r/x" → "link:reddit.com". Subdomains like m./old. fold in. */
    fun linkKey(url: String): String? {
        val host = runCatching { Uri.parse(url).host }.getOrNull()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val trimmed = SUBDOMAIN_NOISE.fold(host) { h, prefix -> h.removePrefix(prefix) }
        return LINK_PREFIX + trimmed
    }

    /**
     * Opens a saved link. Remembered app → straight there. If only browsers
     * can open it → the system default, exactly as before. If an app made for
     * that website is installed (Reddit, YouTube…) → ask once.
     */
    fun openLink(ctx: Context, url: String, forceAsk: Boolean = false): Outcome {
        val intent = linkIntent(url)
        val key = linkKey(url)
        if (!forceAsk && key != null && launchRemembered(ctx, intent, key)) return Outcome.Opened
        val targets = targets(ctx, intent)
        val browsers = browserPackages(ctx)
        val hasSiteApp = targets.any { it.component.packageName !in browsers }
        if (forceAsk && targets.isNotEmpty()) return Outcome.Ask(Request(intent, key, targets))
        if (!hasSiteApp || targets.size < 2) {
            return if (startSafely(ctx, intent)) Outcome.Opened else Outcome.NoApp
        }
        return Outcome.Ask(Request(intent, key, targets))
    }

    /** For links tapped inside the offline reader: honour a remembered choice, never ask. */
    fun openLinkQuietly(ctx: Context, uri: Uri): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        val key = linkKey(uri.toString())
        if (key != null && launchRemembered(ctx, intent, key)) return true
        return startSafely(ctx, intent)
    }

    // ---- Files -------------------------------------------------------------

    /** Opens a file intent (data + type + read grant already set). */
    fun openFile(ctx: Context, intent: Intent, forceAsk: Boolean = false): Outcome {
        val type = intent.type?.lowercase(Locale.ROOT)
        val key = type?.takeIf { it != "*/*" }?.let { TYPE_PREFIX + it }
        if (!forceAsk && key != null && launchRemembered(ctx, intent, key)) return Outcome.Opened
        val targets = targets(ctx, intent)
        return when {
            targets.isEmpty() -> if (startSafely(ctx, intent)) Outcome.Opened else Outcome.NoApp
            targets.size == 1 && !forceAsk ->
                if (startSafely(ctx, Intent(intent).setComponent(targets.first().component))) Outcome.Opened
                else Outcome.NoApp
            else -> Outcome.Ask(Request(intent, key, targets))
        }
    }

    // ---- The pick ----------------------------------------------------------

    /** Called from the sheet. Returns false if the app couldn't be started. */
    fun launch(ctx: Context, request: Request, target: Target, remember: Boolean): Boolean {
        val ok = startSafely(ctx, Intent(request.intent).setComponent(target.component))
        if (ok && remember && request.key != null) save(ctx, request.key, target)
        return ok
    }

    fun rememberedChoices(ctx: Context): List<Remembered> {
        val all = prefs(ctx).all
        return all.keys
            .filter { !it.endsWith(LABEL_SUFFIX) }
            .map { key -> Remembered(key, all[key + LABEL_SUFFIX] as? String ?: key) }
            .sortedWith(compareBy({ !it.isLink }, { it.subject }))
    }

    fun forget(ctx: Context, key: String) {
        prefs(ctx).edit().remove(key).remove(key + LABEL_SUFFIX).apply()
    }

    fun forgetAll(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }

    // ---- Internals ---------------------------------------------------------

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun save(ctx: Context, key: String, target: Target) {
        prefs(ctx).edit()
            .putString(key, target.component.flattenToString())
            .putString(key + LABEL_SUFFIX, target.label)
            .apply()
    }

    /** True when the remembered app took it. An uninstalled app is forgotten. */
    private fun launchRemembered(ctx: Context, intent: Intent, key: String): Boolean {
        val component = prefs(ctx).getString(key, null)
            ?.let(ComponentName::unflattenFromString)
            ?: return false
        val explicit = Intent(intent).setComponent(component)
        if (explicit.resolveActivity(ctx.packageManager) == null || !startSafely(ctx, explicit)) {
            forget(ctx, key)
            return false
        }
        return true
    }

    private fun targets(ctx: Context, intent: Intent): List<Target> {
        val pm = ctx.packageManager
        val browsers = if (intent.type == null) browserPackages(ctx) else emptySet()
        return query(pm, intent)
            .filter { it.activityInfo.packageName != ctx.packageName && it.activityInfo.exported }
            .distinctBy { it.activityInfo.packageName }
            .map { info ->
                Target(
                    component = ComponentName(info.activityInfo.packageName, info.activityInfo.name),
                    label = info.loadLabel(pm).toString(),
                    icon = runCatching { info.loadIcon(pm) }.getOrNull()
                )
            }
            // Apps made for the site first (Reddit above Chrome), then A–Z.
            .sortedWith(compareBy({ it.component.packageName in browsers }, { it.label.lowercase() }))
    }

    /** Apps that open any web page — told apart from apps made for one site. */
    private fun browserPackages(ctx: Context): Set<String> {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse(BROWSER_PROBE_URL))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        return query(ctx.packageManager, probe).map { it.activityInfo.packageName }.toSet()
    }

    private fun query(pm: PackageManager, intent: Intent): List<ResolveInfo> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }
    }.getOrDefault(emptyList())

    private fun startSafely(ctx: Context, intent: Intent): Boolean = try {
        if (ctx !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private val SUBDOMAIN_NOISE = listOf("www.", "m.", "mobile.", "old.", "new.")

    /** A host no site app claims, so only general browsers answer. */
    private const val BROWSER_PROBE_URL = "https://example.com/"
}
