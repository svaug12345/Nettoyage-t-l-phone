package com.svaug.coupdebalai

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton

/**
 * La liste d'une catégorie (gros fichiers, captures, doublons…).
 * Ergonomie : un toucher = cocher/décocher, un appui long = ouvrir le fichier pour vérifier.
 * Le bouton du bas annonce en permanence ce qu'on va gagner : « Supprimer · 12 · 1,2 Go ».
 */
class FilesActivity : AppCompatActivity() {
    /** Une ligne de la liste : soit un titre de groupe (doublons), soit un fichier. */
    private class Row(val header: String?, val entry: FileEntry?)

    private lateinit var cat: Category
    private var rows: List<Row> = emptyList()
    private val selected = HashSet<String>()            // chemins cochés
    private val sizes = HashMap<String, Long>()         // chemin → taille (pour le total du bouton)
    private var byDate = false
    private var firstLoad = true

    private lateinit var list: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var btnDelete: MaterialButton
    private lateinit var btnAll: TextView
    private lateinit var btnSort: TextView
    private val adapter = FilesAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cat = Categories.byId(intent.getStringExtra("cat") ?: Categories.DUPS)
        val s = Scaffold(this, cat.title)
        val isDups = cat.id == Categories.DUPS

        btnSort = Ui.action(this, "Tri : taille") {
            byDate = !byDate
            load()
        }
        if (!isDups) s.bar.addView(btnSort)
        if (cat.swipe) s.bar.addView(Ui.action(this, "Tri express") {
            startActivity(Intent(this, SwipeActivity::class.java).putExtra("cat", cat.id))
        })

        s.add(Ui.text(this, cat.hint + "\nToucher = cocher · appui long = détails et dossier", 13, R.color.muted).apply {
            setPadding(Ui.dp(context, 20), 0, Ui.dp(context, 20), Ui.dp(context, 10))
        })

        // Grille de 3 colonnes ; les titres de groupe et les lignes « liste » occupent toute la largeur
        val grid = GridLayoutManager(this, 3)
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int = if (adapter.getItemViewType(position) == TYPE_CELL) 1 else 3
        }
        list = RecyclerView(this).apply {
            layoutManager = grid
            adapter = this@FilesActivity.adapter
            if (cat.grid) setPadding(Ui.dp(context, 14), 0, Ui.dp(context, 14), 0)
            clipToPadding = false
        }
        emptyView = Ui.empty(this, "Plus rien ici ✨")
        val frame = FrameLayout(this).apply {
            addView(list, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(emptyView, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
        s.add(frame, 1f)

        // Barre du bas, toujours visible : sélection à gauche, action à droite
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.color(context, R.color.surface))
            setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 16), Ui.dp(context, 8))
        }
        btnAll = Ui.action(this, "Tout cocher") { toggleAll() }
        btnDelete = Ui.button(this, "", colorRes = R.color.danger) { delete() }
        bottom.addView(btnAll)
        bottom.addView(btnDelete, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = Ui.dp(this@FilesActivity, 8) })
        s.add(bottom)
    }

    override fun onResume() {
        super.onResume()
        load()   // au retour du Tri express ou d'un aperçu, la liste peut avoir changé
    }

    /** (Re)construit la liste à partir des données de l'analyse. */
    private fun load() {
        val out = ArrayList<Row>()
        sizes.clear()
        if (cat.id == Categories.DUPS) {
            for (group in Scanner.dups) {
                out.add(Row("${group.size} copies · ${Ui.size(this, group[0].size)} chacune", null))
                group.forEach { out.add(Row(null, it)) }
                // Par défaut : on garde la première copie (la plus ancienne) et on coche toutes les autres
                if (firstLoad) group.drop(1).forEach { selected.add(it.path) }
            }
        } else {
            var entries = Categories.entries(cat)
            if (byDate) entries = entries.sortedBy { it.modified }   // les plus anciens en premier
            entries.forEach { out.add(Row(null, it)) }
            if (firstLoad && cat.preselect) entries.forEach { selected.add(it.path) }
        }
        firstLoad = false
        out.forEach { r -> r.entry?.let { sizes[it.path] = it.size } }
        selected.retainAll(sizes.keys)   // on oublie les coches de fichiers qui n'existent plus
        rows = out
        btnSort.text = if (byDate) "Tri : ancienneté" else "Tri : taille"
        emptyView.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        updateBottom()
    }

    private fun updateBottom() {
        val total = selected.sumOf { sizes[it] ?: 0L }
        btnDelete.isEnabled = selected.isNotEmpty()
        btnDelete.alpha = if (selected.isNotEmpty()) 1f else 0.4f
        btnDelete.text = if (selected.isEmpty()) "Cochez des fichiers"
        else "Supprimer · ${selected.size} · ${Ui.size(this, total)}"
        btnAll.text = if (selected.size == sizes.size && sizes.isNotEmpty()) "Tout décocher" else "Tout cocher"
    }

    private fun toggleAll() {
        if (selected.size == sizes.size) selected.clear() else selected.addAll(sizes.keys)
        adapter.notifyDataSetChanged()
        updateBottom()
    }

    private fun delete() {
        val targets = selected.map { it to (sizes[it] ?: 0L) }
        selected.clear()
        Flow.delete(this, targets, onChanged = { load() })
    }

    private inner class FilesAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int): Int = when {
            rows[position].header != null -> TYPE_HEADER
            cat.grid -> TYPE_CELL
            else -> TYPE_ROW
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder = when (viewType) {
            TYPE_HEADER -> HeaderHolder(parent.context)
            TYPE_CELL -> CellHolder(parent.context)
            else -> RowHolder(parent.context)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = rows[position]
            if (holder is HeaderHolder) { holder.label.text = row.header; return }
            val e = row.entry ?: return
            val checked = e.path in selected
            if (holder is CellHolder) {
                holder.emoji.text = e.kind.emoji
                // Pas de vignette possible (musique, document…) : on écrit le nom, sinon toutes les cases se ressemblent
                holder.name.text = if (e.kind == Kind.IMAGE || e.kind == Kind.VIDEO) "" else e.name
                Thumbs.load(e.path, e.kind, holder.thumb)
                holder.size.text = (if (e.kind == Kind.VIDEO) "▶ " else "") + Ui.size(this@FilesActivity, e.size)
                holder.setChecked(checked)
            } else if (holder is RowHolder) {
                holder.setIcon(e.path, e.kind, "📁")
                holder.title.text = e.name
                // Sous-titre : âge + dossier, pour savoir d'où vient le fichier sans l'ouvrir
                holder.sub.text = Ui.ago(e.modified) + " · " + e.dir.name
                holder.right.text = Ui.size(this@FilesActivity, e.size)
                holder.bar.visibility = View.GONE
                holder.setCheck(true, checked)
            }
            holder.itemView.setOnClickListener {
                if (!selected.remove(e.path)) selected.add(e.path)
                val p = holder.bindingAdapterPosition
                if (p != RecyclerView.NO_POSITION) notifyItemChanged(p)
                updateBottom()
            }
            holder.itemView.setOnLongClickListener { Ui.fileSheet(this@FilesActivity, e.path, e.size, e.modified); true }
        }
    }

    companion object {
        const val TYPE_HEADER = 0
        const val TYPE_CELL = 1
        const val TYPE_ROW = 2
    }
}

/** Titre d'un groupe de doublons. */
class HeaderHolder(c: Context) : RecyclerView.ViewHolder(TextView(c)) {
    val label = itemView as TextView

    init {
        label.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP)
        label.textSize = 13f
        label.setTextColor(Ui.color(c, R.color.muted))
        label.setPadding(Ui.dp(c, 6), Ui.dp(c, 18), Ui.dp(c, 6), Ui.dp(c, 4))
    }
}

/** Un cadre toujours carré : sa hauteur est forcée égale à sa largeur. */
class SquareFrame(c: Context) : FrameLayout(c) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
    }
}

/** Une case de la grille : vignette, taille en bas, coche en haut à droite. */
class CellHolder(c: Context) : RecyclerView.ViewHolder(SquareFrame(c)) {
    val thumb = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    val emoji = Ui.text(c, "", 26, R.color.text).apply { gravity = Gravity.CENTER }
    val size = Ui.text(c, "", 11, R.color.text, bold = true)
    val name = Ui.text(c, "", 10, R.color.muted).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
    private val check = Ui.text(c, "✓", 13, R.color.onAccent, bold = true).apply { gravity = Gravity.CENTER }
    private val veil = View(c)   // voile teal posé sur la vignette quand elle est cochée

    init {
        val d = { v: Int -> Ui.dp(c, v) }
        val frame = itemView as SquareFrame
        frame.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP)
        frame.setPadding(d(2), d(2), d(2), d(2))
        val inner = FrameLayout(c).apply {
            background = Ui.round(c, R.color.surface, 10)
            clipToOutline = true
        }
        inner.addView(emoji, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        inner.addView(thumb, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        name.setPadding(d(6), d(6), d(34), 0)   // marge à droite pour ne pas passer sous la coche
        inner.addView(name, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP))
        inner.addView(veil, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        // Bandeau sombre en bas pour que la taille reste lisible sur une photo claire
        size.setPadding(d(6), d(8), d(6), d(4))
        size.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, 0xCC000000.toInt()))
        inner.addView(size, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
        inner.addView(check, FrameLayout.LayoutParams(d(24), d(24), Gravity.TOP or Gravity.END).apply {
            topMargin = d(6); rightMargin = d(6)
        })
        frame.addView(inner, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    fun setChecked(checked: Boolean) {
        val c = itemView.context
        check.text = if (checked) "✓" else ""
        check.background = if (checked) Ui.round(c, R.color.accent, 12)
        else GradientDrawable().apply {
            cornerRadius = Ui.dp(c, 12).toFloat()
            setColor(0x55000000)
            setStroke(Ui.dp(c, 2), Color.WHITE)
        }
        veil.setBackgroundColor(if (checked) 0x663CC2B8 else Color.TRANSPARENT)
    }
}
