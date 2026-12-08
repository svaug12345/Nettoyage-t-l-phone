package com.svaug.coupdebalai

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.net.HttpURLConnection
import java.net.URL

/**
 * Écran d'accueil. Du haut vers le bas, dans l'ordre où on en a besoin :
 * 1. la jauge : où j'en suis ?
 * 2. les suggestions, triées par place à gagner : par quoi je commence ?
 * 3. les outils : tri express, explorateur, applis, corbeille.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private var progress: TextView? = null
    private var gaugeShown = -1f   // dernière valeur affichée par la jauge (pour animer depuis là)

    // Pendant l'analyse, on rafraîchit le compteur de fichiers 4 fois par seconde
    private val tick = object : Runnable {
        override fun run() {
            if (Scanner.scanning) {
                progress?.text = "${Scanner.phase}… ${"%,d".format(Scanner.counted).replace(',', ' ')} fichiers"
                Bg.main.postDelayed(this, 250)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Scaffold(this, getString(R.string.app_name), back = false)
        s.bar.addView(Ui.action(this, "À propos") { about() })
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 16), Ui.dp(context, 4), Ui.dp(context, 16), Ui.dp(context, 32))
        }
        s.add(ScrollView(this).apply { addView(content) }, 1f)
    }

    /** onResume est appelé à chaque retour sur cet écran : c'est là qu'on remet tout à jour. */
    override fun onResume() {
        super.onResume()
        refresh()
    }

    /** Lance l'analyse si elle est à (re)faire, puis affiche l'écran. */
    private fun refresh() {
        if (Scanner.hasAccess() && Scanner.stale && !Scanner.scanning) {
            Bg.run({ Trash.autoPurge(); Scanner.scan() }) { render() }
        }
        render()
    }

    override fun onPause() {
        super.onPause()
        Bg.main.removeCallbacks(tick)
    }

    /** Reconstruit tout l'écran à partir des données actuelles. */
    private fun render() {
        content.removeAllViews()
        progress = null
        Bg.main.removeCallbacks(tick)
        val access = Scanner.hasAccess()
        val trash = if (access) Trash.totalSize() else 0L

        content.addView(gaugeCard(trash))

        if (!access) { content.addView(accessCard(), gap(12)); return }

        if (Scanner.scanning) {
            val card = Ui.card(this, vertical = false).apply { gravity = Gravity.CENTER_VERTICAL }
            card.addView(android.widget.ProgressBar(this), LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28)))
            progress = Ui.text(this, "Analyse en cours…", 15, R.color.text).apply { setPadding(Ui.dp(context, 14), 0, 0, 0) }
            card.addView(progress)
            content.addView(card, gap(12))
            Bg.main.post(tick)
            return
        }

        // Corbeille pleine = place déjà « gagnée » mais pas encore libérée : on le rappelle en premier
        if (trash > 0) {
            val card = Ui.card(this, vertical = false).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.round(context, R.color.dangerSoft)
            }
            card.addView(Ui.badge(this, "🗑️"))
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(context, 12), 0, 0, 0)
                addView(Ui.text(context, "${Ui.size(context, trash)} dans la corbeille", 16, R.color.text, bold = true))
                addView(Ui.text(context, "Touchez pour la vider et libérer la place", 13, R.color.muted))
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            Ui.clickable(card) { startActivity(Intent(this, TrashActivity::class.java)) }
            content.addView(card, gap(12))
        }

        // Suggestions : seulement celles qui ont quelque chose à proposer, la plus « rentable » en premier
        val suggestions = Categories.list
            .map { it to (Scanner.summary[it.id] ?: Pair(0, 0L)) }
            .filter { it.second.first > 0 }
            .sortedByDescending { it.second.second }
        content.addView(sectionTitle(if (suggestions.isEmpty()) "Rien à nettoyer, bravo ✨" else "À nettoyer"))
        for ((cat, sum) in suggestions) {
            val card = Ui.card(this, vertical = false).apply { gravity = Gravity.CENTER_VERTICAL }
            card.addView(Ui.badge(this, cat.emoji))
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 8), 0)
                addView(Ui.text(context, cat.title, 16, R.color.text, bold = true))
                addView(Ui.text(context, "${sum.first} fichier${if (sum.first > 1) "s" else ""}", 13, R.color.muted))
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            card.addView(Ui.text(this, Ui.size(this, sum.second), 16, R.color.accent, bold = true))
            card.addView(Ui.text(this, "  ›", 20, R.color.muted))
            Ui.clickable(card) { startActivity(Intent(this, FilesActivity::class.java).putExtra("cat", cat.id)) }
            content.addView(card, gap(8))
        }

        // Outils : deux rangées de deux grosses tuiles, faciles à viser au pouce
        content.addView(sectionTitle("Outils"))
        content.addView(tileRow(
            tile("👆", "Tri express", "Une photo à la fois : gauche, droite") { chooseSwipe() },
            tile("📂", "Explorer", "Les dossiers, du plus lourd au plus léger") { startActivity(Intent(this, ExplorerActivity::class.java)) },
        ), gap(8))
        content.addView(tileRow(
            tile("📱", "Applications", "Les plus lourdes, les oubliées") { startActivity(Intent(this, AppsActivity::class.java)) },
            tile("🗑️", "Corbeille", if (trash > 0) Ui.size(this, trash) else "Vide") { startActivity(Intent(this, TrashActivity::class.java)) },
        ), gap(8))
        content.addView(Ui.action(this, "↻  Relancer l'analyse") {
            Scanner.stale = true
            refresh()
        }.apply { gravity = Gravity.CENTER }, gap(12))
    }

    private fun gap(topDp: Int) = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, topDp) }

    private fun sectionTitle(s: String) = Ui.text(this, s, 18, R.color.text, bold = true).apply {
        setPadding(Ui.dp(context, 4), Ui.dp(context, 22), 0, Ui.dp(context, 2))
    }

    /** La carte du haut : jauge circulaire + répartition par type de fichier. */
    private fun gaugeCard(trash: Long): View {
        val stat = StatFs(Environment.getDataDirectory().path)
        val total = stat.totalBytes
        val free = stat.availableBytes
        val used = total - free
        val fraction = if (total > 0) used.toFloat() / total else 0f

        val card = Ui.card(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val gauge = GaugeView(this)
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(Ui.text(context, Ui.size(context, free), 30, R.color.text, bold = true).apply { gravity = Gravity.CENTER })
            addView(Ui.text(context, "libres sur ${Ui.size(context, total)}", 13, R.color.muted).apply { gravity = Gravity.CENTER })
        }
        val frame = FrameLayout(this).apply {
            addView(gauge, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(center, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        card.addView(frame, LinearLayout.LayoutParams(Ui.dp(this, 190), Ui.dp(this, 190)))

        // Animation : la jauge part de sa valeur précédente (0 au premier affichage) et glisse vers la nouvelle
        val from = if (gaugeShown < 0f) 0f else gaugeShown
        gaugeShown = fraction
        ValueAnimator.ofFloat(from, fraction).apply {
            duration = 700
            interpolator = DecelerateInterpolator()
            addUpdateListener { gauge.fraction = it.animatedValue as Float }
            start()
        }

        // Répartition : une barre découpée en couleurs + la légende (seulement après une analyse)
        if (Scanner.hasAccess() && !Scanner.scanning && Scanner.all.isNotEmpty()) {
            val parts = ArrayList<Triple<String, Long, Int>>()   // (nom, octets, couleur)
            Scanner.byKind.entries.sortedByDescending { it.value }.forEach {
                parts.add(Triple(it.key.label, it.value, Ui.color(this, it.key.colorRes)))
            }
            if (trash > 0) parts.add(Triple("Corbeille", trash, Ui.color(this, R.color.kTrash)))
            // Ce que l'analyse ne voit pas (applis, système) = l'espace utilisé moins tout le reste
            val system = used - parts.sumOf { it.second }
            if (system > 0) parts.add(Triple("Applis et système", system, Ui.color(this, R.color.kSystem)))

            card.addView(SegBar(this).apply { segments = parts.map { it.second to it.third } },
                LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(this, 10)).apply { topMargin = Ui.dp(this@MainActivity, 14) })
            for ((name, bytes, color) in parts) {
                if (bytes < total / 500) continue   // moins de 0,2 % : on n'encombre pas la légende
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, Ui.dp(context, 8), 0, 0)
                }
                row.addView(View(this).apply {
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(color) }
                }, LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10)))
                row.addView(Ui.text(this, name, 14, R.color.text).apply { setPadding(Ui.dp(context, 10), 0, 0, 0) },
                    LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
                row.addView(Ui.text(this, Ui.size(this, bytes), 14, R.color.muted))
                card.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            }
        }
        return card
    }

    /** Première ouverture : on explique POURQUOI on demande l'accès avant d'envoyer dans les réglages. */
    private fun accessCard(): View {
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Une seule autorisation pour commencer", 18, R.color.text, bold = true))
        card.addView(Ui.text(this,
            "Pour mesurer vos dossiers et repérer les doublons, l'appli doit pouvoir lire tous les fichiers du téléphone.\n\n" +
                "Rien ne sort du téléphone, et rien n'est supprimé sans passer par la corbeille.",
            14, R.color.muted).apply { setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 16)) })
        card.addView(Ui.button(this, "Autoriser l'accès aux fichiers") {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (t: Throwable) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        return card
    }

    private fun tile(emoji: String, title: String, sub: String, onClick: () -> Unit): View {
        val card = Ui.card(this)
        card.addView(Ui.badge(this, emoji))
        card.addView(Ui.text(this, title, 16, R.color.text, bold = true).apply { setPadding(0, Ui.dp(context, 10), 0, 0) })
        card.addView(Ui.text(this, sub, 12, R.color.muted).apply { minLines = 2 })
        Ui.clickable(card, onClick)
        return card
    }

    private fun tileRow(a: View, b: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = Ui.dp(context, 4) })
        addView(b, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { leftMargin = Ui.dp(context, 4) })
    }

    /** Tri express : on choisit d'abord quoi trier. */
    private fun chooseSwipe() {
        if (Scanner.scanning || !Scanner.hasAccess()) return
        val dlg = BottomSheetDialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(context, 12), 0, Ui.dp(context, 20))
        }
        box.addView(Ui.text(this, "Que voulez-vous trier ?", 18, R.color.text, bold = true).apply {
            setPadding(Ui.dp(context, 24), Ui.dp(context, 8), Ui.dp(context, 24), Ui.dp(context, 8))
        })
        for (cat in Categories.list.filter { it.swipe }) {
            val n = Scanner.summary[cat.id]?.first ?: 0
            if (n == 0) continue
            val row = Ui.text(this, "${cat.emoji}   ${cat.title}  ·  $n", 16, R.color.text).apply {
                setPadding(Ui.dp(context, 24), Ui.dp(context, 14), Ui.dp(context, 24), Ui.dp(context, 14))
            }
            Ui.clickable(row) {
                dlg.dismiss()
                startActivity(Intent(this, SwipeActivity::class.java).putExtra("cat", cat.id))
            }
            box.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
        dlg.setContentView(box)
        dlg.show()
    }

    private fun about() {
        AlertDialog.Builder(this)
            .setTitle("Coup de balai ${BuildConfig.VERSION_NAME}")
            .setMessage("Fait de la place sur le téléphone, sans pub et sans rien envoyer sur Internet.\n\n" +
                "Tout ce que vous supprimez passe d'abord par la corbeille (30 jours).\n\n" +
                "À savoir : Android interdit à toute appli de vider le cache des autres applis. " +
                "L'écran Applications vous amène directement au bon réglage.")
            .setPositiveButton("Fermer", null)
            .setNeutralButton("Mise à jour ?") { _, _ -> checkUpdate() }
            .setNegativeButton("Oublier le tri express") { _, _ ->
                Kept.clear(this)
                Ui.toast(this, "Les photos déjà gardées seront reproposées")
            }
            .show()
    }

    /** Compare la version installée avec la dernière publiée sur GitHub (page « Releases » du dépôt). */
    private fun checkUpdate() {
        Bg.run({
            try {
                val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.connectTimeout = 8000
                c.readTimeout = 8000
                val json = c.inputStream.bufferedReader().use { it.readText() }
                org.json.JSONObject(json).getString("tag_name").removePrefix("v")
            } catch (t: Throwable) { "" }
        }) { latest ->
            when {
                latest.isEmpty() -> Ui.toast(this, "Impossible de vérifier (pas de connexion ?)")
                newer(latest, BuildConfig.VERSION_NAME) -> AlertDialog.Builder(this)
                    .setTitle("Version $latest disponible")
                    .setPositiveButton("Télécharger") { _, _ ->
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$REPO/releases/latest")))
                    }
                    .setNegativeButton("Plus tard", null)
                    .show()
                else -> Ui.toast(this, "Vous avez la dernière version")
            }
        }
    }

    /** "1.10.0" est plus récent que "1.9.5" : on compare nombre par nombre, pas en texte. */
    private fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    companion object {
        const val REPO = "svaug12345/Nettoyage-t-l-phone"
    }
}

/** La jauge : un arc de 270° dont la partie colorée représente l'espace utilisé. */
class GaugeView(c: Context) : View(c) {
    var fraction = 0f
        set(v) { field = v; invalidate() }   // invalidate() = « redessine-moi »
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()
    private val track = Ui.color(c, R.color.track)
    private val normal = Ui.color(c, R.color.accent)
    private val full = Ui.color(c, R.color.danger)

    override fun onDraw(canvas: Canvas) {
        val w = width * 0.085f
        paint.strokeWidth = w
        rect.set(w / 2, w / 2, width - w / 2, height - w / 2)
        paint.color = track
        canvas.drawArc(rect, 135f, 270f, false, paint)
        paint.color = if (fraction > 0.9f) full else normal   // rouge au-delà de 90 % : il est temps d'agir
        canvas.drawArc(rect, 135f, 270f * fraction.coerceIn(0f, 1f), false, paint)
    }
}

/** Barre découpée en segments de couleur, proportionnels aux tailles données. */
class SegBar(c: Context) : View(c) {
    var segments: List<Pair<Long, Int>> = emptyList()   // (octets, couleur)
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val total = segments.sumOf { it.first }.toFloat()
        if (total <= 0f) return
        // On découpe le dessin selon un rectangle arrondi, puis on peint les segments bout à bout
        val clip = android.graphics.Path().apply {
            addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), height / 2f, height / 2f, android.graphics.Path.Direction.CW)
        }
        canvas.clipPath(clip)
        var x = 0f
        for ((bytes, color) in segments) {
            val w = width * bytes / total
            paint.color = color
            canvas.drawRect(x, 0f, x + w, height.toFloat(), paint)
            x += w
        }
    }
}

/**
 * Mémoire du Tri express : les photos qu'on a choisi de GARDER ne sont plus reproposées.
 * Stockée dans un simple fichier texte (un chemin par ligne) dans le dossier privé de l'appli.
 */
object Kept {
    private var set: HashSet<String>? = null
    private fun file(c: Context) = java.io.File(c.filesDir, "gardes.txt")

    fun all(c: Context): HashSet<String> {
        set?.let { return it }
        val s = HashSet<String>()
        try { if (file(c).exists()) s.addAll(file(c).readLines()) } catch (t: Throwable) { }
        set = s
        return s
    }

    fun add(c: Context, path: String) {
        if (all(c).add(path)) try { file(c).appendText(path + "\n") } catch (t: Throwable) { }
    }

    fun remove(c: Context, path: String) {
        if (all(c).remove(path)) try { file(c).writeText(all(c).joinToString("\n", postfix = "\n")) } catch (t: Throwable) { }
    }

    fun clear(c: Context) {
        all(c).clear()
        file(c).delete()
    }
}
