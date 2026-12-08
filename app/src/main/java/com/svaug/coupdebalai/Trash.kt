package com.svaug.coupdebalai

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * La corbeille de l'appli : le filet de sécurité.
 * « Supprimer » ne détruit rien : le fichier est DÉPLACÉ dans un dossier caché (.CoupDeBalai/corbeille).
 * Un déplacement sur le même stockage est instantané, même pour une vidéo de 4 Go.
 * La place n'est réellement libérée que quand on vide la corbeille (ou tout seul après 30 jours).
 */
object Trash {
    /** Un élément de la corbeille : [id] = son nom dans le dossier corbeille, [orig] = d'où il vient. */
    class Item(val id: String, val orig: String, val size: Long, val date: Long) {
        val file: File get() = File(dir, id)
        val name: String get() = orig.substringAfterLast('/')
    }

    val base: File get() = File(Environment.getExternalStorageDirectory(), ".CoupDeBalai")
    private val dir: File get() = File(base, "corbeille")
    private val index: File get() = File(base, "index.json")   // la liste des éléments, au format JSON
    private const val KEEP_DAYS = 30

    // @Synchronized : une seule opération sur la corbeille à la fois, même si deux fils s'en servent
    @Synchronized
    fun items(): MutableList<Item> {
        val out = ArrayList<Item>()
        try {
            if (!index.exists()) return out
            val arr = JSONArray(index.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Item(o.getString("id"), o.getString("orig"), o.getLong("size"), o.getLong("date")))
            }
        } catch (t: Throwable) { /* index illisible : on repart d'une liste vide */ }
        return out
    }

    private fun save(list: List<Item>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("orig", it.orig).put("size", it.size).put("date", it.date)) }
        base.mkdirs()
        index.writeText(arr.toString())
    }

    fun totalSize(): Long = items().sumOf { it.size }

    /**
     * Déplace des fichiers ou dossiers vers la corbeille. [targets] = (chemin, taille).
     * Renvoie ceux qui ont réellement été déplacés (un échec laisse le fichier à sa place).
     */
    @Synchronized
    fun move(ctx: Context, targets: List<Pair<String, Long>>): List<Item> {
        dir.mkdirs()
        File(base, ".nomedia").createNewFile()   // dit à la galerie d'ignorer ce dossier
        val list = items()
        val moved = ArrayList<Item>()
        val now = System.currentTimeMillis()
        targets.forEachIndexed { i, (path, size) ->
            val src = File(path)
            // On garde l'extension (.jpg…) pour pouvoir afficher la vignette dans la corbeille
            val ext = src.name.substringAfterLast('.', "")
            val id = "${now}_$i" + if (ext.isNotEmpty() && ext.length <= 5 && !src.isDirectory) ".$ext" else ""
            if (src.renameTo(File(dir, id))) moved.add(Item(id, path, size, now))
        }
        list.addAll(moved)
        save(list)
        forgetInGallery(ctx, moved)
        return moved
    }

    /** Remet des éléments à leur place d'origine. Renvoie le nombre d'éléments restaurés. */
    @Synchronized
    fun restore(ctx: Context, what: List<Item>): Int {
        val list = items()
        var n = 0
        for (item in what) {
            var dest = File(item.orig)
            dest.parentFile?.mkdirs()
            // Si un fichier du même nom a été recréé entre-temps, on n'écrase rien
            if (dest.exists()) dest = File(dest.parentFile, "restauré " + dest.name)
            if (item.file.renameTo(dest)) {
                n++
                list.removeAll { x -> x.id == item.id }
                MediaScannerConnection.scanFile(ctx.applicationContext, arrayOf(dest.absolutePath), null, null)
            }
        }
        save(list)
        Scanner.stale = true   // le téléphone a changé : l'accueil relancera une analyse
        return n
    }

    /** Suppression DÉFINITIVE : c'est ici que la place est réellement libérée. Renvoie les octets libérés. */
    @Synchronized
    fun purge(what: List<Item>): Long {
        val list = items()
        var freed = 0L
        for (item in what) {
            if (item.file.deleteRecursively() || !item.file.exists()) {
                freed += item.size
                list.removeAll { x -> x.id == item.id }
            }
        }
        save(list)
        return freed
    }

    /** Supprime pour de bon ce qui est dans la corbeille depuis plus de 30 jours. */
    fun autoPurge() {
        val limit = System.currentTimeMillis() - KEEP_DAYS * 24L * 3600 * 1000
        val old = items().filter { it.date < limit }
        if (old.isNotEmpty()) purge(old)
    }

    /** Prévient Android que ces fichiers ont bougé, pour qu'ils disparaissent de la galerie. */
    private fun forgetInGallery(ctx: Context, moved: List<Item>) {
        if (moved.isEmpty()) return
        MediaScannerConnection.scanFile(ctx.applicationContext, moved.map { it.orig }.toTypedArray(), null, null)
    }
}
