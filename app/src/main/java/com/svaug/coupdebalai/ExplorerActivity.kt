package com.svaug.coupdebalai

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton

/**
 * Explorateur « par poids » (inspiré de DiskUsage et de l'analyseur de SD Maid) :
 * chaque dossier affiche sa taille totale et une barre montrant sa part dans le dossier parent.
 * On descend en touchant, on remonte avec retour : on trouve vite où part la place.
 */
class ExplorerActivity : AppCompatActivity() {
    /** Une ligne : soit un sous-dossier, soit un fichier. */
    private class Row(val dir: DirNode?, val file: FileEntry?) {
        val path: String get() = dir?.path ?: file!!.path
        val size: Long get() = dir?.size ?: file!!.size
    }

    private var node: DirNode? = null
    private var startPath: String? = null   // dossier demandé par « Voir dans son dossier » (sinon null)
    private var focus: String? = null       // fichier à mettre en évidence dans ce dossier
    private lateinit var list: RecyclerView
    private var rows: List<Row> = emptyList()
    private val selected = HashSet<String>()
    private lateinit var scaffold: Scaffold
    private lateinit var crumbs: TextView
    private lateinit var bottom: LinearLayout
    private lateinit var btnDelete: MaterialButton
    private val adapter = DirAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scaffold = Scaffold(this, "Explorer")
        startPath = intent.getStringExtra("path")
        focus = intent.getStringExtra("focus")
        node = startPath?.let { Scanner.findNode(it) } ?: Scanner.tree
        if (node == null) { Ui.toast(this, "Lancez d'abord l'analyse depuis l'accueil"); finish(); return }

        crumbs = Ui.text(this, "", 13, R.color.muted).apply {
            setPadding(Ui.dp(context, 20), 0, Ui.dp(context, 20), Ui.dp(context, 8))
        }
        scaffold.add(crumbs)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@ExplorerActivity.adapter
        }
        scaffold.add(list, 1f)

        // La barre du bas n'apparaît que quand quelque chose est coché (appui long)
        bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.color(context, R.color.surface))
            setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 16), Ui.dp(context, 8))
        }
        bottom.addView(Ui.action(this, "Annuler") { selected.clear(); load() })
        btnDelete = Ui.button(this, "", colorRes = R.color.danger) { delete() }
        bottom.addView(btnDelete, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = Ui.dp(this@ExplorerActivity, 8) })
        scaffold.add(bottom)

        // Retour : d'abord décocher, sinon remonter d'un dossier, sinon quitter l'écran
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val parent = node?.parent
                when {
                    selected.isNotEmpty() -> { selected.clear(); load() }
                    // Arrivé ici depuis une liste : retour ramène à cette liste, sans remonter tous les dossiers
                    parent != null && node?.path != startPath -> { node = parent; load() }
                    else -> finish()
                }
            }
        })
        load()
        // On fait défiler jusqu'au fichier demandé pour qu'il soit visible tout de suite
        val i = rows.indexOfFirst { it.path == focus }
        if (i >= 0) list.scrollToPosition(i)
    }

    private fun load() {
        // Après une restauration, l'arbre a été reconstruit : on retrouve « notre » dossier par son chemin
        val current = node?.let { Scanner.findNode(it.path) } ?: Scanner.tree ?: return
        node = current
        val out = ArrayList<Row>()
        current.dirs.forEach { out.add(Row(it, null)) }
        current.files.forEach { out.add(Row(null, it)) }
        rows = out.sortedByDescending { it.size }
        selected.retainAll(rows.map { it.path }.toSet())

        scaffold.title.text = current.name
        val rel = current.path.removePrefix(Scanner.root.absolutePath).trim('/')
        crumbs.text = (if (rel.isEmpty()) "" else "/$rel  ·  ") + "${Ui.size(this, current.size)} · ${current.count} fichiers" +
            "\nToucher = ouvrir · appui long = cocher"
        adapter.notifyDataSetChanged()

        val total = rows.filter { it.path in selected }.sumOf { it.size }
        bottom.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        btnDelete.text = "Supprimer · ${selected.size} · ${Ui.size(this, total)}"
    }

    private fun toggle(r: Row) {
        // Garde-fou : le dossier « Android » contient les données des applis, on n'y touche pas en bloc
        if (r.dir != null && r.dir.parent?.parent == null && r.dir.name == "Android") {
            Ui.toast(this, "Ce dossier appartient au système : ouvrez-le pour choisir à l'intérieur")
            return
        }
        if (!selected.remove(r.path)) selected.add(r.path)
        load()
    }

    private fun delete() {
        val targets = rows.filter { it.path in selected }.map { it.path to it.size }
        selected.clear()
        Flow.delete(this, targets, onChanged = { load() })
    }

    private inner class DirAdapter : RecyclerView.Adapter<RowHolder>() {
        override fun getItemCount() = rows.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = RowHolder(parent.context)

        override fun onBindViewHolder(h: RowHolder, position: Int) {
            val r = rows[position]
            val parentSize = node?.size ?: 0L
            if (r.dir != null) {
                h.setIcon(null, null, "📁")
                h.title.text = r.dir.name
                h.sub.text = "${r.dir.count} fichiers"
            } else {
                val f = r.file!!
                h.setIcon(f.path, f.kind, "📄")
                h.title.text = f.name
                h.sub.text = Ui.ago(f.modified)
            }
            // Le fichier d'où l'on vient est écrit en teal pour le repérer d'un coup d'œil
            h.title.setTextColor(Ui.color(this@ExplorerActivity, if (r.path == focus) R.color.accent else R.color.text))
            h.right.text = Ui.size(this@ExplorerActivity, r.size)
            h.bar.visibility = View.VISIBLE
            h.bar.fraction = if (parentSize > 0) r.size.toFloat() / parentSize else 0f
            h.setCheck(selected.isNotEmpty(), r.path in selected)
            h.itemView.setOnClickListener {
                when {
                    selected.isNotEmpty() -> toggle(r)                    // mode sélection : toucher = cocher
                    r.dir != null -> { node = r.dir; load() }             // dossier : on entre
                    else -> Ui.open(this@ExplorerActivity, r.path)        // fichier : aperçu
                }
            }
            h.itemView.setOnLongClickListener { toggle(r); true }
        }
    }
}
