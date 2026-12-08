package com.svaug.coupdebalai

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ThumbnailUtils
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.LruCache
import android.util.Size
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import java.io.File
import java.util.concurrent.Executors

/**
 * Travail en arrière-plan. Android interdit de bloquer le « fil principal » (celui qui dessine l'écran) :
 * tout ce qui est long (analyse, déplacement de fichiers) part sur un autre fil, puis le résultat
 * revient sur le fil principal pour mettre l'écran à jour.
 */
object Bg {
    private val pool = Executors.newCachedThreadPool()
    val main = Handler(Looper.getMainLooper())

    fun <T> run(work: () -> T, done: (T) -> Unit) {
        pool.execute {
            val result = work()
            main.post { done(result) }
        }
    }
}

/** Petits outils pour construire les écrans directement en code (même principe que dans Livres audio). */
object Ui {
    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()
    fun color(c: Context, res: Int): Int = ContextCompat.getColor(c, res)

    /** « 1,2 Go », « 340 Mo »… mis en forme par Android dans la langue du téléphone. */
    fun size(c: Context, bytes: Long): String = Formatter.formatShortFileSize(c, bytes)

    /** « il y a 3 mois », « hier »… */
    fun ago(ms: Long): String =
        DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString()

    fun text(c: Context, s: String, sizeSp: Int, colorRes: Int, bold: Boolean = false) = TextView(c).apply {
        text = s
        textSize = sizeSp.toFloat()
        setTextColor(color(c, colorRes))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    /** Fond de couleur aux coins arrondis (cartes, badges). */
    fun round(c: Context, colorRes: Int, radiusDp: Int = 18) = GradientDrawable().apply {
        setColor(color(c, colorRes))
        cornerRadius = dp(c, radiusDp).toFloat()
    }

    /** L'effet « vague » standard d'Android quand on touche un élément. */
    fun ripple(c: Context): Int = TypedValue().also {
        c.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
    }.resourceId

    /** Une carte : bloc arrondi légèrement plus clair que le fond. */
    fun card(c: Context, vertical: Boolean = true) = LinearLayout(c).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        background = round(c, R.color.surface)
        clipToOutline = true
        setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
    }

    /** Rend une vue cliquable avec l'effet de vague. */
    fun clickable(v: View, onClick: () -> Unit) {
        v.foreground = ContextCompat.getDrawable(v.context, ripple(v.context))
        v.setOnClickListener { onClick() }
    }

    /** Bouton principal (plein) ou secondaire (contour). [colorRes] = couleur du fond ou du contour. */
    fun button(c: Context, label: String, filled: Boolean = true, colorRes: Int = R.color.accent, onClick: () -> Unit): MaterialButton {
        val b = if (filled) MaterialButton(c)
        else MaterialButton(c, null, MaterialR.attr.materialButtonOutlinedStyle)
        b.text = label
        b.isAllCaps = false
        b.textSize = 15f
        b.cornerRadius = dp(c, 26)
        b.minHeight = dp(c, 52)   // grande zone de toucher : confortable au pouce
        if (filled) {
            b.backgroundTintList = ColorStateList.valueOf(color(c, colorRes))
            b.setTextColor(color(c, R.color.onAccent))
        } else {
            b.strokeColor = ColorStateList.valueOf(color(c, colorRes))
            b.setTextColor(color(c, colorRes))
        }
        b.setOnClickListener { onClick() }
        return b
    }

    /** Pastille ronde avec un émoji (sert d'icône aux cartes). */
    fun badge(c: Context, emoji: String, sizeDp: Int = 44) = TextView(c).apply {
        text = emoji
        textSize = sizeDp * 0.42f
        gravity = Gravity.CENTER
        background = round(c, R.color.tealSoft, sizeDp)
        layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
    }

    fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_SHORT).show()

    /** Décale le contenu pour qu'il ne passe pas sous la barre d'état ni la barre de navigation. */
    fun padForSystemBars(v: View) {
        ViewCompat.setOnApplyWindowInsetsListener(v) { view, insets ->
            val s = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(s.left, s.top, s.right, s.bottom)
            insets
        }
    }

    /** Ouvre un fichier dans l'appli adaptée (galerie, lecteur vidéo…) pour le vérifier avant de décider. */
    fun open(c: Context, path: String) {
        try {
            val uri = FileProvider.getUriForFile(c, c.packageName + ".files", File(path))
            val ext = path.substringAfterLast('.', "").lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (t: Throwable) {
            toast(c, "Aucune appli pour ouvrir ce fichier")
        }
    }

    /**
     * Fenêtre d'attente avec une roue qui tourne. À fermer avec dismiss() quand le travail est fini.
     * Elle bloque l'écran exprès : on ne veut pas qu'on relance une action pendant qu'une autre tourne.
     */
    fun wait(a: AppCompatActivity, message: String): AlertDialog {
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(a, 24), dp(a, 24), dp(a, 24), dp(a, 24))
        }
        box.addView(android.widget.ProgressBar(a).apply {
            indeterminateTintList = ColorStateList.valueOf(color(a, R.color.accent))
        }, LinearLayout.LayoutParams(dp(a, 36), dp(a, 36)))
        box.addView(text(a, message, 16, R.color.text).apply { setPadding(dp(a, 18), 0, 0, 0) })
        return AlertDialog.Builder(a).setView(box).setCancelable(false).show()
    }

    /** Ferme une fenêtre sans planter si l'écran a été quitté entre-temps. */
    fun close(d: android.app.Dialog) = try { d.dismiss() } catch (t: Throwable) { }

    /**
     * La « fiche » d'un fichier (appui long) : où il est, son poids, son âge,
     * et deux actions : l'ouvrir, ou aller voir le dossier qui le contient.
     */
    fun fileSheet(a: AppCompatActivity, path: String, size: Long, modified: Long) {
        val dlg = BottomSheetDialog(a)
        val d = { v: Int -> dp(a, v) }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(24), d(20), d(24), d(24))
        }
        val folder = File(path).parent ?: ""
        box.addView(text(a, path.substringAfterLast('/'), 18, R.color.text, bold = true))
        box.addView(text(a, "📂 " + relative(folder), 14, R.color.muted).apply { setPadding(0, d(6), 0, 0) })
        box.addView(text(a, "${size(a, size)} · modifié ${ago(modified)}", 14, R.color.muted).apply { setPadding(0, d(2), 0, d(16)) })
        box.addView(button(a, "Ouvrir le fichier") { dlg.dismiss(); open(a, path) }, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(button(a, "Voir dans son dossier", filled = false) {
            dlg.dismiss()
            // "path" = le dossier à afficher, "focus" = le fichier à mettre en évidence dedans
            a.startActivity(Intent(a, ExplorerActivity::class.java).putExtra("path", folder).putExtra("focus", path))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = d(8) })
        dlg.setContentView(box)
        dlg.show()
    }

    /** Chemin sans le préfixe /storage/emulated/0 : « DCIM/Camera » plutôt que le chemin technique complet. */
    fun relative(path: String): String =
        path.removePrefix(Scanner.root.absolutePath).trim('/').ifEmpty { "Stockage interne" }

    /** Petit texte-bouton de la barre du haut (« Trier », « Tout vider »…). */
    fun action(c: Context, label: String, onClick: () -> Unit) = text(c, label, 14, R.color.accent, bold = true).apply {
        setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12))
        clickable(this, onClick)
    }

    /** Message centré quand une liste est vide. */
    fun empty(c: Context, s: String) = text(c, s, 16, R.color.muted).apply {
        gravity = Gravity.CENTER
        setPadding(dp(c, 32), dp(c, 64), dp(c, 32), dp(c, 64))
    }
}

/**
 * Le squelette commun à tous les écrans : une barre du haut (retour + titre + actions),
 * puis les blocs qu'on ajoute en dessous avec [add].
 */
class Scaffold(a: AppCompatActivity, title: String, back: Boolean = true) {
    val root = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Ui.color(a, R.color.bg))
    }
    val bar = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(a, if (back) 4 else 20), 0, Ui.dp(a, 6), 0)
    }
    val title: TextView = Ui.text(a, title, 21, R.color.text, bold = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    init {
        if (back) bar.addView(ImageButton(a).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Ui.color(a, R.color.text))
            background = null
            setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12))
            contentDescription = "Retour"
            setOnClickListener { a.onBackPressedDispatcher.onBackPressed() }
        })
        bar.addView(this.title, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        root.addView(bar, LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(a, 56)))
        a.setContentView(root)
        Ui.padForSystemBars(root)
    }

    /** Ajoute un bloc. [weight] > 0 = le bloc prend toute la hauteur restante (les listes). */
    fun add(v: View, weight: Float = 0f) {
        root.addView(v, LinearLayout.LayoutParams(Ui.MATCH, if (weight > 0f) 0 else Ui.WRAP, weight))
    }
}

/**
 * Une ligne de liste réutilisée partout (fichiers, dossiers, applis, corbeille) :
 * [vignette ou émoji]  Titre            taille
 *                      sous-titre        ☑
 * avec en option une fine barre de proportion en dessous.
 */
class RowHolder(c: Context) : RecyclerView.ViewHolder(LinearLayout(c)) {
    val thumb = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    val emoji = Ui.text(c, "", 20, R.color.text).apply { gravity = Gravity.CENTER }
    val title = Ui.text(c, "", 15, R.color.text).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }
    val sub = Ui.text(c, "", 12, R.color.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    val right = Ui.text(c, "", 14, R.color.text, bold = true)
    val check = Ui.text(c, "✓", 13, R.color.onAccent, bold = true).apply { gravity = Gravity.CENTER }
    val bar = ProportionBar(c)
    private val box = itemView as LinearLayout

    init {
        val d = { v: Int -> Ui.dp(c, v) }
        box.orientation = LinearLayout.VERTICAL
        box.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP)
        box.setPadding(d(16), d(9), d(16), d(9))
        box.foreground = ContextCompat.getDrawable(c, Ui.ripple(c))

        val line = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val icon = FrameLayout(c).apply {
            background = Ui.round(c, R.color.surface, 10)
            clipToOutline = true
            addView(emoji, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(thumb, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        line.addView(icon, LinearLayout.LayoutParams(d(46), d(46)))
        val texts = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(12), 0, d(10), 0)
            addView(title)
            addView(sub)
        }
        line.addView(texts, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        line.addView(right)
        line.addView(check, LinearLayout.LayoutParams(d(24), d(24)).apply { leftMargin = d(12) })
        box.addView(line)
        box.addView(bar, LinearLayout.LayoutParams(Ui.MATCH, d(4)).apply { topMargin = d(8); leftMargin = d(58) })
    }

    /** Affiche la case : cochée (pastille teal), décochée (cercle vide) ou masquée. */
    fun setCheck(visible: Boolean, checked: Boolean) {
        val c = itemView.context
        check.visibility = if (visible) View.VISIBLE else View.GONE
        check.text = if (checked) "✓" else ""
        check.background = if (checked) Ui.round(c, R.color.accent, 12)
        else GradientDrawable().apply {
            cornerRadius = Ui.dp(c, 12).toFloat()
            setStroke(Ui.dp(c, 2), Ui.color(c, R.color.muted))
        }
        itemView.setBackgroundColor(if (checked) Ui.color(c, R.color.tealSoft) else 0)
    }

    /** Vignette pour une photo/vidéo, sinon l'émoji de la famille de fichier. */
    fun setIcon(path: String?, kind: Kind?, fallbackEmoji: String) {
        emoji.text = kind?.emoji ?: fallbackEmoji
        if (path != null && kind != null) Thumbs.load(path, kind, thumb) else { thumb.tag = null; thumb.setImageDrawable(null) }
    }
}

/** Fine barre horizontale remplie à [fraction] (0 à 1) : la part d'un dossier dans son parent. */
class ProportionBar(c: Context) : View(c) {
    var fraction = 0f
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val track = Ui.color(c, R.color.track)
    private val fill = Ui.color(c, R.color.accent)

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        paint.color = track
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, r, r, paint)
        paint.color = fill
        rect.set(0f, 0f, (width * fraction).coerceAtLeast(height.toFloat()), height.toFloat())
        canvas.drawRoundRect(rect, r, r, paint)
    }
}

/**
 * Chargement des vignettes (petites images d'aperçu).
 * - Fabriquées sur des fils d'arrière-plan pour que le défilement reste fluide.
 * - Gardées dans un cache en mémoire limité à 32 Mo : repasser sur une photo est instantané.
 */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)

    fun load(path: String, kind: Kind, into: ImageView, px: Int = 256) {
        val key = "$px:$path"
        // Les lignes d'une liste sont recyclées : l'étiquette (tag) permet de vérifier, quand l'image
        // arrive, que la vue attend toujours CETTE image et pas une autre.
        into.tag = key
        val ready = cache.get(key)
        if (ready != null) { into.setImageBitmap(ready); return }
        into.setImageDrawable(null)
        if (kind != Kind.IMAGE && kind != Kind.VIDEO) return
        pool.execute {
            val bmp = make(path, kind, px) ?: return@execute
            cache.put(key, bmp)
            Bg.main.post { if (into.tag == key) into.setImageBitmap(bmp) }
        }
    }

    /** Prépare une vignette d'avance (la photo suivante du Tri express). */
    fun warm(path: String, kind: Kind, px: Int) {
        val key = "$px:$path"
        if (cache.get(key) != null) return
        pool.execute { make(path, kind, px)?.let { cache.put(key, it) } }
    }

    private fun make(path: String, kind: Kind, px: Int): Bitmap? = try {
        if (kind == Kind.VIDEO) ThumbnailUtils.createVideoThumbnail(File(path), Size(px, px), null)
        else ThumbnailUtils.createImageThumbnail(File(path), Size(px, px), null)
    } catch (t: Throwable) {
        null   // fichier abîmé ou format inconnu : on laisse l'émoji
    }
}

/**
 * Ce qui se passe juste après une suppression, identique dans tous les écrans :
 * un panneau monte du bas et propose de libérer la place tout de suite, ou d'annuler.
 */
object Flow {
    /**
     * Déplace [targets] (chemin, taille) vers la corbeille, puis affiche le panneau de résultat.
     * [onChanged] est appelé chaque fois que les données ont changé (pour rafraîchir la liste).
     */
    fun delete(a: AppCompatActivity, targets: List<Pair<String, Long>>, onChanged: () -> Unit, onClosed: () -> Unit = {}) {
        if (targets.isEmpty()) return
        val waiting = Ui.wait(a, "Déplacement vers la corbeille…")
        Bg.run({ Trash.move(a, targets) }) { moved ->
            Ui.close(waiting)
            Scanner.forget(moved.map { it.orig })
            onChanged()
            if (moved.size < targets.size) Ui.toast(a, "${targets.size - moved.size} élément(s) n'ont pas pu être déplacés")
            if (moved.isEmpty()) onClosed() else result(a, moved, onChanged, onClosed)
        }
    }

    private fun result(a: AppCompatActivity, moved: List<Trash.Item>, onChanged: () -> Unit, onClosed: () -> Unit) {
        val total = moved.sumOf { it.size }
        val dlg = BottomSheetDialog(a)
        val d = { v: Int -> Ui.dp(a, v) }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(24), d(20), d(24), d(24))
        }
        box.addView(Ui.text(a, "✨ ${Ui.size(a, total)} à libérer", 22, R.color.text, bold = true))
        box.addView(Ui.text(a, "${moved.size} élément(s) déplacé(s) dans la corbeille. Ils y restent 30 jours, sauf si vous libérez la place maintenant.",
            14, R.color.muted).apply { setPadding(0, d(6), 0, d(18)) })
        box.addView(Ui.button(a, "Libérer ${Ui.size(a, total)} maintenant") {
            dlg.dismiss()
            val waiting = Ui.wait(a, "Libération de la place…")
            Bg.run({ Trash.purge(moved) }) { freed ->
                Ui.close(waiting)
                Ui.toast(a, "${Ui.size(a, freed)} libérés 🎉")
            }
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, d(8), 0, 0) }
        row.addView(Ui.button(a, "Annuler", filled = false, colorRes = R.color.muted) {
            dlg.dismiss()
            // Annuler = tout remettre en place, puis refaire l'analyse pour retrouver des données justes
            val waiting = Ui.wait(a, "Remise en place…")
            Bg.run({ Trash.restore(a, moved); Scanner.scan() }) { Ui.close(waiting); onChanged() }
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = d(8) })
        row.addView(Ui.button(a, "Plus tard", filled = false) { dlg.dismiss() }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        box.addView(row)
        dlg.setContentView(box)
        dlg.setOnDismissListener { onClosed() }
        dlg.show()
    }
}
