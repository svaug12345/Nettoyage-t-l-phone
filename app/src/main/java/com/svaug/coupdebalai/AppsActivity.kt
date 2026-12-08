package com.svaug.coupdebalai

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Les applications installées, de la plus lourde à la plus légère (ou les plus oubliées d'abord).
 * Toucher une appli propose : la désinstaller, ou ouvrir sa fiche Android pour vider son cache.
 */
class AppsActivity : AppCompatActivity() {
    private class App(val pkg: String, val label: String, val icon: Drawable?, val size: Long, val cache: Long, val lastUsed: Long)

    private var apps: List<App> = emptyList()
    private var byUnused = false
    private lateinit var head: LinearLayout
    private lateinit var btnSort: TextView
    private val adapter = AppsAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Scaffold(this, "Applications")
        btnSort = Ui.action(this, "Tri : taille") {
            byUnused = !byUnused
            sortAndShow()
        }
        s.bar.addView(btnSort)
        head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 16), 0, Ui.dp(context, 16), Ui.dp(context, 8))
        }
        s.add(head)
        s.add(RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@AppsActivity.adapter
        }, 1f)
    }

    /** Au retour des réglages ou après une désinstallation, on recharge la liste. */
    override fun onResume() {
        super.onResume()
        head.removeAllViews()
        if (!hasUsageAccess()) {
            // Sans cette autorisation la liste s'affiche quand même, mais sans tailles ni dates
            val card = Ui.card(this)
            card.addView(Ui.text(this, "Voir la taille de chaque appli", 16, R.color.text, bold = true))
            card.addView(Ui.text(this,
                "Il faut autoriser « l'accès aux données d'utilisation ».\n\n" +
                    "Android répond « L'accès a été refusé à cette appli » ? C'est une protection contre les applis " +
                    "installées hors Play Store. Pour la lever :\n" +
                    "1. touchez « Fiche de l'appli » ci-dessous ;\n" +
                    "2. menu ⋮ en haut à droite → « Autoriser les paramètres restreints » ;\n" +
                    "3. revenez ici et touchez « Autoriser ».",
                13, R.color.muted).apply { setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 12)) })
            card.addView(Ui.button(this, "Autoriser") {
                try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (t: Throwable) { Ui.toast(this, "Réglage introuvable") }
            }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            card.addView(Ui.button(this, "Fiche de l'appli", filled = false) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@AppsActivity, 8) })
            head.addView(card)
        }
        // Lire la taille de chaque appli prend une ou deux secondes : on le montre au lieu d'afficher une liste vide
        val loading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            setPadding(0, Ui.dp(context, 16), 0, Ui.dp(context, 8))
            addView(android.widget.ProgressBar(context), LinearLayout.LayoutParams(Ui.dp(context, 24), Ui.dp(context, 24)))
            addView(Ui.text(context, "   Lecture des applications…", 14, R.color.muted))
        }
        if (apps.isEmpty()) head.addView(loading)
        Bg.run({ loadApps() }) { apps = it; head.removeView(loading); sortAndShow() }
    }

    private fun hasUsageAccess(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
    }

    /** Lit la liste des applis, leur taille et leur dernière ouverture. Lent : en arrière-plan. */
    private fun loadApps(): List<App> {
        val pm = packageManager
        val usage = hasUsageAccess()
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val packages = pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.toSet()

        // Dernière ouverture de chaque appli sur les 12 derniers mois
        val last = HashMap<String, Long>()
        if (usage) {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            usm.queryUsageStats(UsageStatsManager.INTERVAL_YEARLY, now - 365L * 24 * 3600 * 1000, now)?.forEach {
                if (it.lastTimeUsed > (last[it.packageName] ?: 0L)) last[it.packageName] = it.lastTimeUsed
            }
        }
        val ssm = getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        val out = ArrayList<App>()
        for (pkg in packages) {
            if (pkg == packageName) continue
            try {
                val info = pm.getApplicationInfo(pkg, 0)
                // Les applis du système ne se désinstallent pas : inutile de les proposer
                if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
                var size = 0L
                var cache = 0L
                if (usage) try {
                    val st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
                    size = st.appBytes + st.dataBytes   // dataBytes inclut déjà le cache
                    cache = st.cacheBytes
                } catch (t: Throwable) { }
                out.add(App(pkg, pm.getApplicationLabel(info).toString(), pm.getApplicationIcon(info), size, cache, last[pkg] ?: 0L))
            } catch (t: Throwable) { /* appli désinstallée entre-temps */ }
        }
        return out
    }

    private fun sortAndShow() {
        apps = if (byUnused) apps.sortedBy { it.lastUsed } else apps.sortedByDescending { it.size }
        btnSort.text = if (byUnused) "Tri : oubliées" else "Tri : taille"
        adapter.notifyDataSetChanged()
    }

    private fun options(app: App) {
        val dlg = BottomSheetDialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 24), Ui.dp(context, 20), Ui.dp(context, 24), Ui.dp(context, 24))
        }
        box.addView(Ui.text(this, app.label, 20, R.color.text, bold = true))
        box.addView(Ui.text(this, describe(app), 14, R.color.muted).apply { setPadding(0, Ui.dp(context, 4), 0, Ui.dp(context, 16)) })
        box.addView(Ui.button(this, "Désinstaller", colorRes = R.color.danger) {
            dlg.dismiss()
            // Android affiche sa propre fenêtre de confirmation
            startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}")))
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        box.addView(Ui.button(this, "Vider le cache (réglages Android)", filled = false) {
            dlg.dismiss()
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")))
            Ui.toast(this, "Stockage → Vider le cache")
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@AppsActivity, 8) })
        dlg.setContentView(box)
        dlg.show()
    }

    private fun describe(app: App): String {
        val parts = ArrayList<String>()
        if (app.cache > 0) parts.add("dont ${Ui.size(this, app.cache)} de cache")
        parts.add(if (app.lastUsed > 0) "ouverte ${Ui.ago(app.lastUsed)}" else "pas ouverte depuis longtemps")
        return parts.joinToString(" · ")
    }

    private inner class AppsAdapter : RecyclerView.Adapter<RowHolder>() {
        override fun getItemCount() = apps.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = RowHolder(parent.context)

        override fun onBindViewHolder(h: RowHolder, position: Int) {
            val app = apps[position]
            h.emoji.text = "📱"
            h.thumb.tag = null   // pas de vignette de fichier ici : on pose directement l'icône de l'appli
            h.thumb.setImageDrawable(app.icon)
            h.title.text = app.label
            h.sub.text = describe(app)
            h.right.text = if (app.size > 0) Ui.size(this@AppsActivity, app.size) else ""
            h.bar.visibility = View.GONE
            h.setCheck(false, false)
            h.itemView.setOnClickListener { options(app) }
        }
    }
}
