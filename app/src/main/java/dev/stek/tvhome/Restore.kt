package dev.stek.tvhome

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast

/**
 * "Togli TVHome": gives the TV back its own Home, then uninstalls TVHome.
 * An app cannot switch back on a package disabled with adb (pm disable-user), so the user does that one step
 * in the system page we open. TVHome is never uninstalled while no other Home is enabled: the TV would be left without one.
 */
object Restore {
    private val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    private val off = setOf(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER)
    // the stock Android TV / Google TV homes go first when more than one is switched off
    private val stock = listOf("com.google.android.tvlauncher", "com.google.android.apps.tv.launcherx", "com.google.android.leanbacklauncher")
    private const val STEP = "restore_target"

    /** Other Homes the system can start right now. Settings' FallbackHome has a negative priority and is not a real Home. */
    private fun liveHomes(a: Activity) = a.packageManager.queryIntentActivities(home, 0)
        .filter { it.activityInfo.packageName != a.packageName && it.priority >= 0 }

    /** Homes switched off as a whole app. Setup wizards only disable their own activity, so they stay out of this list. */
    private fun offHomes(a: Activity): List<String> {
        val pm = a.packageManager
        return pm.queryIntentActivities(home, PackageManager.MATCH_DISABLED_COMPONENTS).map { it.activityInfo.packageName }.distinct()
            .filter { it != a.packageName && runCatching { pm.getApplicationEnabledSetting(it) }.getOrNull() in off }
            .sortedBy { stock.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }
    }

    private fun label(a: Activity, pkg: String) = runCatching {
        a.packageManager.getApplicationLabel(a.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)).toString()
    }.getOrDefault("la Home originale")

    private fun prefs(a: Activity) = a.getSharedPreferences("home", Activity.MODE_PRIVATE)

    /** The explanation screen, with Annulla focused so a stray OK does nothing. */
    fun start(a: Activity) {
        val target = if (liveHomes(a).isEmpty()) offHomes(a).firstOrNull() else null
        if (target == null && liveHomes(a).isEmpty()) {
            ask(a, "Non si può togliere TVHome", "Su questa TV non c'è un'altra Home da rimettere: senza TVHome resterebbe senza schermata principale.",
                "Ho capito", null, null)
            return
        }
        val steps = if (target == null) "Si apre la richiesta di disinstallazione: conferma con OK."
            else "1.  Si apre la scheda di «${label(a, target)}»: scegli «Attiva».\n\n2.  Premi Indietro: torni qui e confermi la disinstallazione."
        ask(a, "Togliere TVHome da questa TV?",
            "La TV torna alla sua Home originale, com'era prima.\n\n$steps\n\nI titoli in «Continua» di TVHome si perdono. Per riaverla bisogna reinstallarla.",
            "Annulla", "Inizia") { if (target == null) uninstall(a) else enable(a, target) }
    }

    /** Called from the Home's onResume: back from the system page, either the last step or the missing one. */
    fun resume(a: Activity) {
        val target = prefs(a).getString(STEP, null) ?: return
        val name = label(a, target)
        if (liveHomes(a).isNotEmpty()) {
            ask(a, "Ultimo passo", "«$name» è di nuovo attiva.\n\nConferma la disinstallazione di TVHome: dopo, il tasto Home porta alla Home originale.",
                "Tengo TVHome", "Disinstalla", onNo = {
                    prefs(a).edit().remove(STEP).apply()
                    Toast.makeText(a, "Se la TV apre l'altra Home, spegni «$name» da Impostazioni › App", Toast.LENGTH_LONG).show()
                }) { uninstall(a) }
        } else {
            ask(a, "Manca un passo", "«$name» è ancora spenta.\n\nNella sua scheda scegli «Attiva», poi premi Indietro.",
                "Annulla", "Riapri la scheda", onNo = { prefs(a).edit().remove(STEP).apply() }) { enable(a, target) }
        }
    }

    private fun enable(a: Activity, pkg: String) {
        prefs(a).edit().putString(STEP, pkg).apply()
        runCatching { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }
            .recoverCatching { a.startActivity(Intent(Settings.ACTION_APPLICATION_SETTINGS)) } // some TVs lack the per-app page: open the app list
    }

    // the flag stays set: if the uninstall is cancelled, resume() offers it again
    private fun uninstall(a: Activity) = a.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.packageName}")))

    /** A dialog whose safe button ([no]) takes the focus. */
    private fun ask(a: Activity, title: String, msg: String, no: String, yes: String?, onNo: (() -> Unit)? = null, onYes: (() -> Unit)? = null) {
        val b = AlertDialog.Builder(a).setTitle(title).setMessage(msg).setNegativeButton(no) { _, _ -> onNo?.invoke() }
        if (yes != null) b.setPositiveButton(yes) { _, _ -> onYes?.invoke() }
        b.show().getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
    }
}
