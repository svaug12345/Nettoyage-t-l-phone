package com.svaug.coupdebalai

import android.os.Environment
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * L'analyse du stockage. Elle parcourt tous les dossiers UNE fois et garde le résultat en mémoire :
 * - [tree] : l'arbre des dossiers avec leurs tailles (pour l'explorateur)
 * - [all]  : la liste à plat de tous les fichiers (pour les catégories)
 * - [dups] : les groupes de fichiers identiques
 * Tous les écrans lisent ces mêmes données, donc naviguer dans l'appli est instantané.
 */
object Scanner {
    val root: File get() = Environment.getExternalStorageDirectory()   // /storage/emulated/0

    // @Volatile : la valeur est écrite par le fil d'analyse et lue par le fil d'affichage
    @Volatile var tree: DirNode? = null
    @Volatile var all: List<FileEntry> = emptyList()
    @Volatile var dups: List<List<FileEntry>> = emptyList()
    /** Résumé par catégorie : id → (nombre de fichiers, octets récupérables). */
    @Volatile var summary: Map<String, Pair<Int, Long>> = emptyMap()
    /** Octets par famille de fichiers (barre de répartition). */
    @Volatile var byKind: Map<Kind, Long> = emptyMap()

    @Volatile var scanning = false
    /** true = les données ne reflètent plus le téléphone (premier lancement, restauration…) → à refaire. */
    @Volatile var stale = true
    @Volatile var counted = 0
    @Volatile var phase = ""
    /** Dossier de premier niveau en cours d'analyse (affiché pour montrer que ça avance). */
    @Volatile var current = ""
    /** Avancement de 0 à 1 quand on peut le mesurer (étape doublons), sinon -1 = durée inconnue. */
    @Volatile var fraction = -1f

    fun hasAccess(): Boolean = Environment.isExternalStorageManager()

    /** Lance l'analyse complète. BLOQUANT : à appeler hors du fil principal (voir Bg.run). */
    fun scan() {
        if (scanning) return
        scanning = true
        counted = 0
        fraction = -1f
        phase = "Étape 1 sur 2 · Analyse des fichiers"
        try {
            val list = ArrayList<FileEntry>(50_000)
            val r = DirNode(root.absolutePath, "Stockage interne", null)
            walk(root, r, list, 0)
            phase = "Étape 2 sur 2 · Recherche des doublons"
            val d = findDups(list)
            // On ne remplace les anciennes données qu'à la fin, d'un coup : l'écran ne voit jamais un état à moitié fait
            tree = r
            all = list
            dups = d
            summarize()
            stale = false
        } finally {
            fraction = -1f
            scanning = false
        }
    }

    /** Parcours récursif : un dossier appelle la même fonction sur chacun de ses sous-dossiers. */
    private fun walk(dir: File, node: DirNode, out: ArrayList<FileEntry>, depth: Int) {
        val children = dir.listFiles() ?: return   // null = dossier interdit (ex. Android/data) : on passe
        val trash = Trash.base.absolutePath
        for (f in children) {
            if (depth == 0) current = f.name
            if (f.isDirectory) {
                if (f.absolutePath == trash || depth > 40) continue   // on n'analyse pas notre propre corbeille
                val n = DirNode(f.absolutePath, f.name, node)
                walk(f, n, out, depth + 1)
                node.dirs.add(n)
                node.size += n.size
                node.count += n.count
            } else {
                val e = FileEntry(f.absolutePath, f.length(), f.lastModified(), Kind.of(f.name), node)
                node.files.add(e)
                node.size += e.size
                node.count++
                out.add(e)
                counted++
            }
        }
    }

    /**
     * Doublons = fichiers au contenu identique, même s'ils n'ont pas le même nom.
     * Astuce de rapidité : deux fichiers identiques ont forcément la même taille. On ne compare
     * donc que ceux qui partagent leur taille, en calculant leur « empreinte » (voir [signature]).
     */
    private fun findDups(list: List<FileEntry>): List<List<FileEntry>> {
        val result = ArrayList<List<FileEntry>>()
        val candidates = list.filter { it.size >= 50_000 }   // en dessous de 50 Ko, le gain ne vaut pas le temps de calcul
            .groupBy { it.size }
            .values.filter { it.size > 1 }
        // On sait d'avance combien de fichiers il faut lire : on peut donc afficher un vrai pourcentage
        val total = candidates.sumOf { it.size }.coerceAtLeast(1)
        var done = 0
        for (sameSize in candidates) {
            val bySignature = HashMap<String, ArrayList<FileEntry>>()
            for (e in sameSize) {
                val sig = signature(e)
                done++
                fraction = done.toFloat() / total
                if (sig != null) bySignature.getOrPut(sig) { ArrayList() }.add(e)
            }
            // Dans chaque groupe, la première copie est celle qu'on recommande de garder
            bySignature.values.filter { it.size > 1 }.forEach { g ->
                result.add(g.sortedWith(compareBy<FileEntry>({ keepPenalty(it) }, { it.modified })))
            }
        }
        // Les groupes qui feraient gagner le plus de place en premier
        return result.sortedByDescending { it[0].size * (it.size - 1) }
    }

    /**
     * « Pénalité » d'une copie : plus elle est élevée, moins la copie mérite d'être celle qu'on garde.
     * On préfère garder l'original bien rangé plutôt que la copie reçue par messagerie,
     * celle qui traîne dans Téléchargements ou celle qui s'appelle « photo (1).jpg ».
     */
    private val copyName = Regex("""\(\d+\)\.|copie|copy""")
    private fun keepPenalty(e: FileEntry): Int {
        val low = e.path.lowercase()
        var p = 0
        if (low.contains("/download/")) p += 2
        if (low.contains("whatsapp") || low.contains("telegram") || low.contains("/android/")) p += 2
        if (copyName.containsMatchIn(low.substringAfterLast('/'))) p += 1
        return p
    }

    /**
     * Empreinte MD5 du contenu : deux contenus identiques donnent la même empreinte.
     * Jusqu'à 8 Mo on lit tout le fichier. Au-delà (vidéos), on lit 1 Mo au début, au milieu et à la fin :
     * à taille égale c'est largement suffisant, et ça évite de relire des gigaoctets.
     */
    private fun signature(e: FileEntry): String? = try {
        val md = MessageDigest.getInstance("MD5")
        val chunk = 1024 * 1024
        val buf = ByteArray(chunk)
        RandomAccessFile(e.path, "r").use { raf ->
            val starts: List<Long> =
                if (e.size <= 8L * chunk) (0 until e.size step chunk.toLong()).toList()
                else listOf(0L, e.size / 2, e.size - chunk)
            for (s in starts) {
                raf.seek(s)
                val n = raf.read(buf)
                if (n > 0) md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (t: Throwable) {
        null   // fichier illisible : on ne le considère pas comme un doublon
    }

    /** Recalcule les totaux affichés sur l'accueil. */
    fun summarize() {
        val counts = HashMap<String, Int>()
        val sizes = HashMap<String, Long>()
        val kinds = HashMap<Kind, Long>()
        val cats = Categories.list.filter { it.id != Categories.DUPS }
        for (e in all) {
            kinds[e.kind] = (kinds[e.kind] ?: 0L) + e.size
            val low = e.path.lowercase()
            for (c in cats) if (c.pick(e, low)) {
                counts[c.id] = (counts[c.id] ?: 0) + 1
                sizes[c.id] = (sizes[c.id] ?: 0L) + e.size
            }
        }
        // Doublons : ce qu'on récupère = toutes les copies SAUF une par groupe
        counts[Categories.DUPS] = dups.sumOf { it.size - 1 }
        sizes[Categories.DUPS] = dups.sumOf { it[0].size * (it.size - 1) }
        summary = Categories.list.associate { it.id to Pair(counts[it.id] ?: 0, sizes[it.id] ?: 0L) }
        byKind = kinds
    }

    /** Retrouve un dossier de l'arbre à partir de son chemin (null s'il n'existe pas). */
    fun findNode(path: String): DirNode? {
        val t = tree ?: return null
        if (path == t.path) return t
        if (!path.startsWith(t.path + "/")) return null
        var cur: DirNode = t
        for (seg in path.substring(t.path.length + 1).split('/')) {
            cur = cur.dirs.firstOrNull { it.name == seg } ?: return null
        }
        return cur
    }

    /**
     * Retire des données en mémoire les fichiers ou dossiers qui viennent de partir à la corbeille,
     * et corrige les tailles de tous les dossiers parents. Évite de refaire toute l'analyse.
     */
    fun forget(paths: Collection<String>) {
        val set = paths.toHashSet()
        // 1) Dossiers entiers
        val prefixes = ArrayList<String>()
        for (p in set) {
            val n = findNode(p) ?: continue
            val parent = n.parent ?: continue
            parent.dirs.remove(n)
            bubble(parent, -n.size, -n.count)
            prefixes.add("$p/")
        }
        fun inRemovedDir(e: FileEntry) = prefixes.any { e.path.startsWith(it) }
        // 2) Fichiers isolés
        val keep = ArrayList<FileEntry>(all.size)
        for (e in all) {
            if (e.path in set) {
                e.dir.files.remove(e)
                bubble(e.dir, -e.size, -1)
            } else if (!inRemovedDir(e)) keep.add(e)
        }
        all = keep
        dups = dups.map { g -> g.filter { it.path !in set && !inRemovedDir(it) } }.filter { it.size > 1 }
        summarize()
    }

    /** Fait « remonter » un changement de taille jusqu'à la racine. */
    private fun bubble(from: DirNode, dSize: Long, dCount: Int) {
        var n: DirNode? = from
        while (n != null) {
            n.size += dSize
            n.count += dCount
            n = n.parent
        }
    }
}
