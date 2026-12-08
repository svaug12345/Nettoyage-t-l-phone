package com.svaug.coupdebalai

import java.io.File

/**
 * Les grandes familles de fichiers. On les reconnaît à l'extension du nom (.jpg, .mp4…),
 * ce qui est instantané (pas besoin d'ouvrir le fichier).
 */
enum class Kind(val label: String, val emoji: String, val colorRes: Int) {
    IMAGE("Photos et images", "🖼️", R.color.kImage),
    VIDEO("Vidéos", "🎬", R.color.kVideo),
    AUDIO("Musique et audio", "🎵", R.color.kAudio),
    DOC("Documents", "📄", R.color.kDoc),
    APK("Fichiers d'installation", "📦", R.color.kApk),
    OTHER("Autres fichiers", "📁", R.color.kOther);

    companion object {
        // Dictionnaire extension → famille, construit une seule fois
        private val byExt = HashMap<String, Kind>().apply {
            "jpg jpeg png gif webp heic heif bmp dng raw".split(' ').forEach { put(it, IMAGE) }
            "mp4 mkv mov avi webm 3gp m4v ts".split(' ').forEach { put(it, VIDEO) }
            "mp3 m4a m4b aac ogg opus flac wav amr".split(' ').forEach { put(it, AUDIO) }
            "pdf doc docx xls xlsx ppt pptx txt odt ods epub csv zip rar 7z".split(' ').forEach { put(it, DOC) }
            "apk xapk apks".split(' ').forEach { put(it, APK) }
        }

        fun of(name: String): Kind = byExt[name.substringAfterLast('.', "").lowercase()] ?: OTHER
    }
}

/** Un fichier trouvé pendant l'analyse. [dir] = le dossier qui le contient (pour mettre à jour les tailles). */
class FileEntry(
    val path: String,
    val size: Long,
    val modified: Long,
    val kind: Kind,
    val dir: DirNode,
) {
    val name: String get() = path.substringAfterLast('/')
}

/**
 * Un dossier dans l'arbre du stockage. [size] et [count] comptent TOUT ce qu'il contient,
 * sous-dossiers compris : c'est ce qui permet à l'explorateur d'afficher les plus gros en premier.
 */
class DirNode(val path: String, val name: String, val parent: DirNode?) {
    var size = 0L
    var count = 0
    val dirs = ArrayList<DirNode>()
    val files = ArrayList<FileEntry>()
}

/**
 * Une « suggestion de nettoyage » de l'écran d'accueil (comme les cartes de Files by Google).
 * - [grid]      : affichage en grille de vignettes (photos, vidéos) plutôt qu'en liste
 * - [preselect] : tout est coché d'avance (fichiers sans valeur : APK, temporaires…)
 * - [swipe]     : peut aussi se trier en « Tri express » (une photo à la fois)
 * - [pick]      : la règle qui dit si un fichier appartient à cette catégorie
 */
class Category(
    val id: String,
    val emoji: String,
    val title: String,
    val hint: String,
    val grid: Boolean,
    val preselect: Boolean,
    val swipe: Boolean,
    val pick: (FileEntry, String) -> Boolean,   // (fichier, chemin en minuscules)
)

object Categories {
    const val DUPS = "dups"
    private const val DAY = 24L * 3600 * 1000

    private fun isScreenshot(e: FileEntry, low: String) =
        e.kind == Kind.IMAGE && (low.contains("/screenshots/") || low.substringAfterLast('/').startsWith("screenshot"))

    private val downloads: String by lazy { File(Scanner.root, "Download").absolutePath.lowercase() + "/" }

    val list: List<Category> = listOf(
        // Les doublons ont un traitement à part (voir Scanner.findDups) : la règle ici ne sert pas
        Category(DUPS, "👯", "Doublons", "Une copie de chaque fichier est gardée (la plus ancienne). Les autres sont cochées.",
            grid = true, preselect = true, swipe = false) { _, _ -> false },
        Category("big", "🐘", "Gros fichiers", "Tout ce qui dépasse 100 Mo.",
            grid = false, preselect = false, swipe = false) { e, _ -> e.size >= 100_000_000L },
        Category("videos", "🎬", "Vidéos", "Classées de la plus lourde à la plus légère.",
            grid = true, preselect = false, swipe = true) { e, _ -> e.kind == Kind.VIDEO },
        Category("screens", "📸", "Captures d'écran", "Souvent utiles cinq minutes, puis oubliées.",
            grid = true, preselect = false, swipe = true) { e, low -> isScreenshot(e, low) },
        Category("chat", "💬", "WhatsApp et messageries", "Photos, vidéos, vocaux et documents reçus. Vos conversations ne sont pas touchées.",
            grid = true, preselect = false, swipe = true) { e, low ->
            e.kind != Kind.OTHER && e.kind != Kind.APK &&
                (low.contains("whatsapp") || low.contains("telegram") || low.contains("/signal/") || low.contains("messenger")) &&
                !low.contains("/databases/") && !low.contains("/backups/")   // on ne propose JAMAIS les sauvegardes
        },
        Category("downloads", "📥", "Vieux téléchargements", "Dans Téléchargements depuis plus de 30 jours.",
            grid = false, preselect = false, swipe = false) { e, low ->
            low.startsWith(downloads) && e.modified < System.currentTimeMillis() - 30 * DAY
        },
        Category("apk", "📦", "Fichiers d'installation", "Les APK ne servent plus une fois l'appli installée.",
            grid = false, preselect = true, swipe = false) { e, _ -> e.kind == Kind.APK },
        Category("junk", "🧹", "Fichiers temporaires", "Restes de téléchargements, journaux et miniatures : sans risque.",
            grid = false, preselect = true, swipe = false) { e, low ->
            val ext = low.substringAfterLast('.', "")
            ext in JUNK_EXT || low.contains("/.thumbnails/") || low.endsWith("/thumbs.db") || low.endsWith("/.ds_store")
        },
        Category("photos", "🖼️", "Photos de l'appareil", "Le dossier de l'appareil photo, à trier tranquillement.",
            grid = true, preselect = false, swipe = true) { e, low ->
            e.kind == Kind.IMAGE && low.contains("/dcim/") && !isScreenshot(e, low)
        },
    )

    private val JUNK_EXT = setOf("tmp", "temp", "log", "bak", "crdownload", "part")

    fun byId(id: String): Category = list.first { it.id == id }

    /** Les fichiers d'une catégorie, du plus gros au plus petit. */
    fun entries(cat: Category): List<FileEntry> =
        if (cat.id == DUPS) Scanner.dups.flatten()
        else Scanner.all.filter { cat.pick(it, it.path.lowercase()) }.sortedByDescending { it.size }
}
