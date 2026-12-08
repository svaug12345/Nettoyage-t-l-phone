package com.svaug.coupdebalai

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton

/**
 * La corbeille : un gros bouton pour tout vider (c'est LE moment où la place est libérée),
 * et la possibilité de cocher quelques éléments pour les restaurer.
 */
class TrashActivity : AppCompatActivity() {
    private var items: List<Trash.Item> = emptyList()
    private val selected = HashSet<String>()   // identifiants cochés
    private lateinit var head: TextView
    private lateinit var emptyView: TextView
    private lateinit var btnMain: MaterialButton
    private lateinit var btnRestore: MaterialButton
    private val adapter = TrashAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Scaffold(this, "Corbeille")
        head = Ui.text(this, "", 13, R.color.muted).apply {
            setPadding(Ui.dp(context, 20), 0, Ui.dp(context, 20), Ui.dp(context, 8))
        }
        s.add(head)
        emptyView = Ui.empty(this, "La corbeille est vide 🎉")
        val list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@TrashActivity.adapter
        }
        s.add(FrameLayout(this).apply {
            addView(list, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(emptyView, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }, 1f)

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.color(context, R.color.surface))
            setPadding(Ui.dp(context, 16), Ui.dp(context, 8), Ui.dp(context, 16), Ui.dp(context, 8))
        }
        btnRestore = Ui.button(this, "Restaurer", filled = false) { restore() }
        btnMain = Ui.button(this, "", colorRes = R.color.danger) { purge() }
        bottom.addView(btnRestore, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = Ui.dp(this@TrashActivity, 8) })
        bottom.addView(btnMain, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        s.add(bottom)
        load()
    }

    private fun load() {
        items = Trash.items().sortedByDescending { it.size }
        selected.retainAll(items.map { it.id }.toSet())
        emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        head.text = if (items.isEmpty()) "" else "Suppression automatique après 30 jours · cochez pour restaurer"
        adapter.notifyDataSetChanged()
        updateBottom()
    }

    /** Les éléments concernés par les boutons : ceux cochés, ou TOUS si rien n'est coché. */
    private fun chosen(): List<Trash.Item> = if (selected.isEmpty()) items else items.filter { it.id in selected }

    private fun updateBottom() {
        val total = chosen().sumOf { it.size }
        btnRestore.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        btnMain.isEnabled = items.isNotEmpty()
        btnMain.alpha = if (items.isNotEmpty()) 1f else 0.4f
        btnMain.text = when {
            items.isEmpty() -> "Rien à vider"
            selected.isEmpty() -> "Tout vider · ${Ui.size(this, total)}"
            else -> "Supprimer · ${selected.size} · ${Ui.size(this, total)}"
        }
    }

    /** Seule action irréversible de l'appli : c'est la seule qui demande une confirmation. */
    private fun purge() {
        val what = chosen()
        val total = what.sumOf { it.size }
        AlertDialog.Builder(this)
            .setTitle("Libérer ${Ui.size(this, total)} ?")
            .setMessage("${what.size} élément(s) seront supprimés définitivement.")
            .setPositiveButton("Supprimer") { _, _ ->
                val waiting = Ui.wait(this, "Libération de la place…")
                Bg.run({ Trash.purge(what) }) { freed ->
                    Ui.close(waiting)
                    Ui.toast(this, "${Ui.size(this, freed)} libérés 🎉")
                    selected.clear()
                    load()
                }
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun restore() {
        val what = chosen()
        val waiting = Ui.wait(this, "Remise en place…")
        Bg.run({ Trash.restore(this, what) }) { n ->
            Ui.close(waiting)
            Ui.toast(this, "$n élément(s) remis à leur place")
            selected.clear()
            load()
        }
    }

    private inner class TrashAdapter : RecyclerView.Adapter<RowHolder>() {
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = RowHolder(parent.context)

        override fun onBindViewHolder(h: RowHolder, position: Int) {
            val item = items[position]
            val isDir = item.file.isDirectory
            // La vignette est lue dans la corbeille (là où le fichier se trouve maintenant)
            h.setIcon(if (isDir) null else item.file.absolutePath, if (isDir) null else Kind.of(item.name), "📁")
            h.title.text = item.name
            h.sub.text = "Supprimé ${Ui.ago(item.date)}"
            h.right.text = Ui.size(this@TrashActivity, item.size)
            h.bar.visibility = View.GONE
            h.setCheck(true, item.id in selected)
            h.itemView.setOnClickListener { _ ->
                if (!selected.remove(item.id)) selected.add(item.id)
                val p = h.bindingAdapterPosition
                if (p != RecyclerView.NO_POSITION) notifyItemChanged(p)
                updateBottom()
            }
            h.itemView.setOnLongClickListener { _ -> Ui.open(this@TrashActivity, item.file.absolutePath); true }
        }
    }
}
