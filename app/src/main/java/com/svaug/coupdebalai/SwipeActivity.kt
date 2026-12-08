package com.svaug.coupdebalai

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs

/**
 * Tri express : une photo (ou vidéo) à la fois, en plein écran.
 * Glisser à gauche = supprimer, à droite = garder. Les gros boutons du bas font la même chose.
 * Rien n'est touché avant d'appuyer sur « Terminer » : on peut revenir en arrière à tout moment.
 */
class SwipeActivity : AppCompatActivity() {
    private var items: List<FileEntry> = emptyList()
    private var pos = 0
    private val toDelete = ArrayList<FileEntry>()
    private val history = ArrayList<Boolean>()   // pour chaque photo déjà vue : true = à supprimer

    private lateinit var card: FrameLayout
    private lateinit var image: ImageView
    private lateinit var lblKeep: TextView
    private lateinit var lblDelete: TextView
    private lateinit var counter: TextView
    private lateinit var info: TextView
    private var downX = 0f
    private var busy = false   // true pendant l'animation de sortie d'une carte

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cat = Categories.byId(intent.getStringExtra("cat") ?: "photos")
        val s = Scaffold(this, "Tri express")
        s.bar.addView(Ui.action(this, "Terminer") { finishFlow() })
        val d = { v: Int -> Ui.dp(this, v) }

        // Photos et vidéos de la catégorie, sans celles qu'on a déjà décidé de garder
        val kept = Kept.all(this)
        items = Categories.entries(cat).filter { (it.kind == Kind.IMAGE || it.kind == Kind.VIDEO) && it.path !in kept }

        counter = Ui.text(this, "", 13, R.color.muted).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, d(8)) }
        s.add(counter)

        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        lblKeep = stamp("GARDER", R.color.ok)
        lblDelete = stamp("SUPPRIMER", R.color.danger)
        card = FrameLayout(this).apply {
            background = Ui.round(context, R.color.surface, 22)
            clipToOutline = true
            addView(image, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(lblKeep, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply { topMargin = d(20); leftMargin = d(20) })
            addView(lblDelete, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.END).apply { topMargin = d(20); rightMargin = d(20) })
        }
        val holder = FrameLayout(this).apply {
            setPadding(d(16), 0, d(16), 0)
            addView(card, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        s.add(holder, 1f)

        info = Ui.text(this, "", 13, R.color.muted).apply { gravity = Gravity.CENTER; setPadding(d(16), d(10), d(16), d(4)) }
        Ui.clickable(info) { items.getOrNull(pos)?.let { Ui.fileSheet(this, it.path, it.size, it.modified) } }
        s.add(info)

        // Trois gros boutons ronds, dans le même ordre que le geste : supprimer à gauche, garder à droite
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, d(8), 0, d(16))
        }
        buttons.addView(roundButton("✕", R.color.danger, 68) { fling(true) })
        buttons.addView(roundButton("↶", R.color.track, 52) { undo() }, LinearLayout.LayoutParams(d(52), d(52)).apply { leftMargin = d(28); rightMargin = d(28) })
        buttons.addView(roundButton("✓", R.color.ok, 68) { fling(false) })
        s.add(buttons)

        // Le geste : la carte suit le doigt, penche un peu, et le tampon GARDER/SUPPRIMER apparaît
        card.setOnTouchListener { v, ev ->
            if (busy) return@setOnTouchListener true
            val limit = v.width * 0.28f   // distance à dépasser pour valider le geste
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> downX = ev.rawX
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    v.translationX = dx
                    v.rotation = dx / 45f
                    lblKeep.alpha = (dx / limit).coerceIn(0f, 1f)
                    lblDelete.alpha = (-dx / limit).coerceIn(0f, 1f)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = ev.rawX - downX
                    when {
                        abs(dx) > limit -> fling(dx < 0)
                        abs(dx) < Ui.dp(this, 8) && ev.actionMasked == MotionEvent.ACTION_UP -> {
                            resetCard(true)
                            items.getOrNull(pos)?.let { Ui.open(this, it.path) }   // simple toucher = ouvrir en grand
                        }
                        else -> resetCard(true)
                    }
                }
            }
            true
        }

        // Bouton retour : si des choix sont en attente, on demande quoi en faire plutôt que de les perdre
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (toDelete.isEmpty()) finish()
                else AlertDialog.Builder(this@SwipeActivity)
                    .setTitle("${toDelete.size} élément(s) à supprimer")
                    .setMessage("Voulez-vous appliquer vos choix ?")
                    .setPositiveButton("Supprimer") { _, _ -> finishFlow() }
                    .setNegativeButton("Abandonner") { _, _ -> finish() }
                    .show()
            }
        })

        show()
    }

    private fun stamp(label: String, colorRes: Int) = Ui.text(this, label, 22, colorRes, bold = true).apply {
        alpha = 0f
        setPadding(Ui.dp(context, 12), Ui.dp(context, 4), Ui.dp(context, 12), Ui.dp(context, 4))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = Ui.dp(context, 10).toFloat()
            setColor(0xAA000000.toInt())
            setStroke(Ui.dp(context, 3), Ui.color(context, colorRes))
        }
    }

    private fun roundButton(symbol: String, colorRes: Int, sizeDp: Int, onClick: () -> Unit): View =
        Ui.text(this, symbol, sizeDp / 2 - 6, if (colorRes == R.color.track) R.color.text else R.color.onAccent, bold = true).apply {
            gravity = Gravity.CENTER
            background = Ui.round(context, colorRes, sizeDp)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(Ui.dp(context, sizeDp), Ui.dp(context, sizeDp))
            Ui.clickable(this, onClick)
        }

    /** Affiche l'élément courant (et prépare le suivant pour qu'il s'affiche sans attendre). */
    private fun show() {
        resetCard(false)
        val e = items.getOrNull(pos)
        if (e == null) {
            if (toDelete.isEmpty()) { Ui.toast(this, "Tout est trié ✨"); finish() } else finishFlow()
            return
        }
        Thumbs.load(e.path, e.kind, image, BIG)
        items.getOrNull(pos + 1)?.let { Thumbs.warm(it.path, it.kind, BIG) }
        val freed = toDelete.sumOf { it.size }
        counter.text = "${pos + 1} sur ${items.size}" + if (freed > 0) "  ·  ${Ui.size(this, freed)} à libérer" else ""
        info.text = "ⓘ " + (if (e.kind == Kind.VIDEO) "▶ Vidéo · " else "") + "${Ui.size(this, e.size)} · ${Ui.ago(e.modified)} · ${e.dir.name}"
    }

    private fun resetCard(animated: Boolean) {
        lblKeep.alpha = 0f
        lblDelete.alpha = 0f
        if (animated) card.animate().translationX(0f).rotation(0f).alpha(1f).setDuration(150).start()
        else { card.animate().cancel(); card.translationX = 0f; card.rotation = 0f; card.alpha = 1f }
    }

    /** Fait sortir la carte de l'écran (à gauche si on supprime), puis enregistre la décision. */
    private fun fling(delete: Boolean) {
        val e = items.getOrNull(pos) ?: return
        if (busy) return
        busy = true
        (if (delete) lblDelete else lblKeep).alpha = 1f
        card.animate()
            .translationX(if (delete) -card.width * 1.3f else card.width * 1.3f)
            .rotation(if (delete) -18f else 18f)
            .alpha(0f).setDuration(180)
            .withEndAction {
                busy = false
                history.add(delete)
                if (delete) toDelete.add(e) else Kept.add(this, e.path)
                pos++
                show()
            }.start()
    }

    /** Revient sur l'élément précédent et annule la décision prise. */
    private fun undo() {
        if (pos == 0 || busy) return
        pos--
        val wasDelete = history.removeAt(history.size - 1)
        val e = items[pos]
        if (wasDelete) toDelete.remove(e) else Kept.remove(this, e.path)
        show()
    }

    /** Applique les choix : tout ce qui est « à supprimer » part à la corbeille, puis l'écran se ferme. */
    private fun finishFlow() {
        if (toDelete.isEmpty()) { finish(); return }
        val targets = toDelete.map { it.path to it.size }
        toDelete.clear()
        Flow.delete(this, targets, onChanged = {}, onClosed = { finish() })
    }

    companion object {
        const val BIG = 1080   // taille (en pixels) de l'aperçu plein écran
    }
}
