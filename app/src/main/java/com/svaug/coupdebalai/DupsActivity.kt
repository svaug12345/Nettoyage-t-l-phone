package com.svaug.coupdebalai

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton

/**
 * Doublons, version « facile à décider ».
 * Chaque groupe est un bloc : en haut le fichier (nom, vignette, gain), en dessous ses copies,
 * chacune désignée par son DOSSIER, avec une étiquette claire : GARDÉE ou SUPPRIMÉE.
 * Une seule question par groupe : « laquelle je garde ? » → on touche celle qu'on préfère.
 * L'appli propose déjà un choix (voir Scanner.keepPenalty), donc on peut aussi ne rien toucher.
 */
class DupsActivity : AppCompatActivity() {
    /** Une ligne : l'en-tête d'un groupe ([copy] = null) ou une de ses copies. */
    private class Row(val group: List<FileEntry>, val copy: FileEntry?)

    private var rows: List<Row> = emptyList()
    private val toDelete = HashSet<String>()   // chemins des copies marquées SUPPRIMÉE
    private var firstLoad = true
    private lateinit var emptyView: TextView
    private lateinit var btnDelete: MaterialButton
    private lateinit var btnMode: TextView
    private val adapter = DupsAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Scaffold(this, "Doublons")
        s.add(Ui.text(this,
            "Les copies sont strictement identiques : en supprimer une ne fait rien perdre.\n" +
                "Touchez la copie que vous préférez garder · appui long = détails et dossier",
            13, R.color.muted).apply { setPadding(Ui.dp(context, 20), 0, Ui.dp(context, 20), Ui.dp(context, 10)) })

        emptyView = Ui.empty(this, "Aucun doublon ✨")
        val list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@DupsActivity.adapter
        }
        s.add(FrameLayout(this).apply {
            addView(list, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(emptyView, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }, 1f)

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.color(context, R.color.surface))
            setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 16), Ui.dp(context, 8))
        }
        // Bascule : tout garder (on décide groupe par groupe) ↔ revenir au choix proposé par l'appli
        btnMode = Ui.action(this, "") {
            if (toDelete.isEmpty()) autoChoice() else toDelete.clear()
            adapter.notifyDataSetChanged()
            updateBottom()
        }
        btnDelete = Ui.button(this, "", colorRes = R.color.danger) { delete() }
        bottom.addView(btnMode)
        bottom.addView(btnDelete, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = Ui.dp(this@DupsActivity, 8) })
        s.add(bottom)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    /** Choix automatique : dans chaque groupe on garde la première copie (la mieux rangée), on supprime les autres. */
    private fun autoChoice() {
        toDelete.clear()
        Scanner.dups.forEach { g -> g.drop(1).forEach { toDelete.add(it.path) } }
    }

    private fun load() {
        if (firstLoad) { autoChoice(); firstLoad = false }
        val out = ArrayList<Row>()
        val existing = HashSet<String>()
        for (g in Scanner.dups) {
            out.add(Row(g, null))
            g.forEach { out.add(Row(g, it)); existing.add(it.path) }
        }
        toDelete.retainAll(existing)
        rows = out
        emptyView.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        updateBottom()
    }

    private fun updateBottom() {
        var total = 0L
        Scanner.dups.forEach { g -> g.forEach { if (it.path in toDelete) total += it.size } }
        btnDelete.isEnabled = toDelete.isNotEmpty()
        btnDelete.alpha = if (toDelete.isNotEmpty()) 1f else 0.4f
        btnDelete.text = if (toDelete.isEmpty()) "Rien à supprimer"
        else "Supprimer ${toDelete.size} copies · ${Ui.size(this, total)}"
        btnMode.text = if (toDelete.isEmpty()) "Choix auto" else "Tout garder"
    }

    /**
     * Toucher une copie :
     * - si elle était SUPPRIMÉE, elle devient GARDÉE (et, quand il n'y a que deux copies,
     *   l'autre devient SUPPRIMÉE : on a simplement inversé le choix) ;
     * - si elle était GARDÉE, elle devient SUPPRIMÉE… sauf si c'est la dernière gardée :
     *   on ne laisse jamais supprimer TOUTES les copies d'un fichier.
     */
    private fun tap(group: List<FileEntry>, copy: FileEntry) {
        if (copy.path in toDelete) {
            toDelete.remove(copy.path)
            if (group.size == 2) group.forEach { if (it !== copy) toDelete.add(it.path) }
        } else {
            val kept = group.count { it.path !in toDelete }
            if (kept <= 1) { Ui.toast(this, "Il faut garder au moins une copie"); return }
            toDelete.add(copy.path)
        }
        adapter.notifyDataSetChanged()
        updateBottom()
    }

    private fun delete() {
        val targets = ArrayList<Pair<String, Long>>()
        Scanner.dups.forEach { g -> g.forEach { if (it.path in toDelete) targets.add(it.path to it.size) } }
        toDelete.clear()
        Flow.delete(this, targets, onChanged = { load() })
    }

    private inner class DupsAdapter : RecyclerView.Adapter<RowHolder>() {
        override fun getItemCount() = rows.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = RowHolder(parent.context)

        override fun onBindViewHolder(h: RowHolder, position: Int) {
            val a = this@DupsActivity
            val row = rows[position]
            val first = row.group[0]
            val copy = row.copy
            h.bar.visibility = View.GONE
            h.setCheck(false, false)
            if (copy == null) {
                // En-tête du groupe : quel fichier, combien de copies, combien on gagne avec le choix actuel
                val gain = row.group.filter { it.path in toDelete }.sumOf { it.size }
                h.setIcon(first.path, first.kind, "📄")
                h.title.text = first.name
                h.sub.text = "${row.group.size} copies identiques · ${Ui.size(a, first.size)} chacune"
                h.right.text = if (gain > 0) "− ${Ui.size(a, gain)}" else ""
                h.right.setTextColor(Ui.color(a, R.color.accent))
                h.itemView.setBackgroundColor(Ui.color(a, R.color.surface))
                h.itemView.setOnClickListener(null)
                h.itemView.setOnLongClickListener { Ui.fileSheet(a, first.path, first.size, first.modified); true }
            } else {
                // Une copie : ce qui la distingue des autres, c'est son dossier (et parfois son nom)
                val deleted = copy.path in toDelete
                h.setIcon(null, null, if (deleted) "🗑️" else "✅")
                h.title.text = Ui.relative(copy.dir.path)
                h.sub.text = (if (copy.name != first.name) copy.name + " · " else "") + "modifié " + Ui.ago(copy.modified)
                h.right.text = if (deleted) "SUPPRIMÉE" else "GARDÉE"
                h.right.setTextColor(Ui.color(a, if (deleted) R.color.danger else R.color.ok))
                h.itemView.alpha = 1f
                h.itemView.setOnClickListener { tap(row.group, copy) }
                h.itemView.setOnLongClickListener { Ui.fileSheet(a, copy.path, copy.size, copy.modified); true }
            }
        }
    }
}
