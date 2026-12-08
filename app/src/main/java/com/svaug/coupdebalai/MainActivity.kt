package com.svaug.coupdebalai

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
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
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Écran d'accueil. Du haut vers le bas, dans l'ordre où on en a besoin :
 * 1. la jauge : où j'en suis ?
 * 2. les suggestions, triées par place à gagner : par quoi je commence ?
 * 3. les outils : tri express, explorateur, applis, corbeille.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private var progress: TextView? = null      // « Étape 1 sur 2 · Analyse des fichiers »
    private var detail: TextView? = null        // « 12 345 fichiers · DCIM » ou « 42 % »
    private var scanBar: ProgressBar? = null
    private var sweep: ObjectAnimator? = null   // le balai qui se balance pendant l'analyse
    private var gaugeShown = -1f   // dernière valeur affichée par la jauge (pour animer depuis là)

    // Pendant l'analyse, on rafraîchit le compteur de fichiers 4 fois par seconde
    private val tick = object : Runnable {
        override fun run() {
            if (Scanner.scanning) {
                val f = Scanner.fraction
                progress?.text = Scanner.phase
                if (f >= 0f) {
                    // Étape doublons : on connaît le total, donc vraie barre + pourcentage
                    detail?.text = "${(f * 100).toInt()} % · comparaison du contenu des fichiers"
                    scanBar?.isIndeterminate = false
                    scanBar?.progress = (f * 1000).toInt()
                } else {
                    // Étape analyse : durée inconnue, la barre « va et vient » et on montre le dossier en cours
                    detail?.text = "${"%,d".format(Scanner.counted).replace(',', ' ')} fichiers · ${Scanner.current}"
                    scanBar?.isIndeterminate = true
                }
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
        // Au lancement : y a-t-il une version plus récente ? Si oui, une carte apparaît en haut de l'accueil
        Updates.checkOnce { if (!Scanner.scanning) render() }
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
        detail = null
        scanBar = null
        sweep?.cancel()
        sweep = null
        Bg.main.removeCallbacks(tick)
        val access = Scanner.hasAccess()
        val trash = if (access) Trash.totalSize() else 0L

        content.addView(gaugeCard(trash))

        if (!access) { content.addView(accessCard(), gap(12)); return }

        if (Scanner.scanning) {
            content.addView(scanCard(), gap(12))
            Bg.main.post(tick)
            return
        }

        // Une version plus récente attend sur GitHub : on le signale tout en haut
        Updates.available?.let { r ->
            val card = Ui.card(this, vertical = false).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.round(context, R.color.tealSoft)
            }
            card.addView(Ui.badge(this, "⬇️"))
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(context, 12), 0, 0, 0)
                addView(Ui.text(context, "Version ${r.version} disponible", 16, R.color.text, bold = true))
                addView(Ui.text(context, "Touchez pour l'installer (vous avez la ${BuildConfig.VERSION_NAME})", 13, R.color.muted))
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            Ui.clickable(card) { Updates.install(this, r) }
            content.addView(card, gap(12))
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
            Ui.clickable(card) {
                if (cat.id == Categories.DUPS) startActivity(Intent(this, DupsActivity::class.java))
                else startActivity(Intent(this, FilesActivity::class.java).putExtra("cat", cat.id))
            }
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

    /** Carte affichée pendant l'analyse : balai animé, étape en cours, barre de progression. */
    private fun scanCard(): View {
        val card = Ui.card(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val broom = Ui.text(this, "🧹", 40, R.color.text).apply { gravity = Gravity.CENTER }
        card.addView(broom)
        // Le balai oscille de -18° à +18°, sans fin, tant que la carte est affichée
        sweep = ObjectAnimator.ofFloat(broom, "rotation", -18f, 18f).apply {
            duration = 450
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        progress = Ui.text(this, "Préparation…", 16, R.color.text, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 10))
        }
        card.addView(progress)
        scanBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            isIndeterminate = true
            progressTintList = ColorStateList.valueOf(Ui.color(context, R.color.accent))
            indeterminateTintList = ColorStateList.valueOf(Ui.color(context, R.color.accent))
        }
        card.addView(scanBar, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        detail = Ui.text(this, "", 13, R.color.muted).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, Ui.dp(context, 8), 0, 0)
        }
        card.addView(detail, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        return card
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
            .setNeutralButton("Mettre à jour") { _, _ -> Updates.checkNow(this) }
            .setNegativeButton("Oublier le tri express") { _, _ ->
                Kept.clear(this)
                Ui.toast(this, "Les photos déjà gardées seront reproposées")
            }
            .show()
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
