package com.svaug.coupdebalai

import android.content.Intent
import android.content.res.ColorStateList
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mises à jour sans passer par le navigateur :
 * 1. on demande à GitHub quelle est la dernière version publiée (page « Releases » du dépôt) ;
 * 2. si elle est plus récente, on télécharge son APK dans le dossier temporaire de l'appli ;
 * 3. on le confie à l'installateur d'Android, qui demande une confirmation.
 */
object Updates {
    const val REPO = "svaug12345/Nettoyage-t-l-phone"

    class Release(val version: String, val apkUrl: String)

    /** La version plus récente trouvée (null = à jour, ou pas encore vérifié). */
    @Volatile var available: Release? = null
    private var checked = false

    /** Interroge GitHub. Réseau = lent : à appeler en arrière-plan. Renvoie null si injoignable. */
    fun latest(): Release? = try {
        val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 8000
        c.readTimeout = 8000
        val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        // Une release contient plusieurs fichiers (APK, AAB) : on cherche celui qui finit par .apk
        val assets = json.getJSONArray("assets")
        var apk = ""
        for (i in 0 until assets.length()) {
            val url = assets.getJSONObject(i).getString("browser_download_url")
            if (url.endsWith(".apk")) apk = url
        }
        if (apk.isEmpty()) null else Release(json.getString("tag_name").removePrefix("v"), apk)
    } catch (t: Throwable) {
        null
    }

    /** "1.10.0" est plus récent que "1.9.5" : on compare nombre par nombre, pas en texte. */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** Vérification discrète, une seule fois par lancement de l'appli. [onFound] si une version attend. */
    fun checkOnce(onFound: () -> Unit) {
        if (checked) return
        checked = true
        Bg.run({ latest() }) { r ->
            if (r != null && newer(r.version, BuildConfig.VERSION_NAME)) {
                available = r
                onFound()
            }
        }
    }

    /** Vérification demandée à la main (« À propos ») : on dit toujours ce qu'on a trouvé. */
    fun checkNow(a: AppCompatActivity) {
        val waiting = Ui.wait(a, "Recherche d'une mise à jour…")
        Bg.run({ latest() }) { r ->
            Ui.close(waiting)
            when {
                r == null -> Ui.toast(a, "Impossible de vérifier (pas de connexion ?)")
                newer(r.version, BuildConfig.VERSION_NAME) -> { available = r; install(a, r) }
                else -> Ui.toast(a, "Vous avez déjà la dernière version (${BuildConfig.VERSION_NAME})")
            }
        }
    }

    /** Télécharge l'APK en affichant une barre de progression, puis lance l'installation. */
    fun install(a: AppCompatActivity, r: Release) {
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true   // tant qu'on ne connaît pas la taille du fichier
            progressTintList = ColorStateList.valueOf(Ui.color(a, R.color.accent))
            indeterminateTintList = ColorStateList.valueOf(Ui.color(a, R.color.accent))
        }
        val label = Ui.text(a, "Connexion…", 14, R.color.muted)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(a, 24), Ui.dp(a, 20), Ui.dp(a, 24), Ui.dp(a, 8))
            addView(bar, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            addView(label)
        }
        val dlg = AlertDialog.Builder(a)
            .setTitle("Téléchargement de la version ${r.version}")
            .setView(box).setCancelable(false).show()

        Bg.run({
            try {
                val dir = File(a.cacheDir, "updates")
                dir.deleteRecursively()   // on ne garde pas les anciens APK : ce serait un comble ici
                dir.mkdirs()
                val out = File(dir, "CoupDeBalai-${r.version}.apk")
                val c = URL(r.apkUrl).openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 20000
                val total = c.contentLengthLong
                var done = 0L
                var lastPercent = -1
                c.inputStream.use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            val percent = if (total > 0) (done * 100 / total).toInt() else -1
                            // On ne dérange le fil d'affichage que quand le pourcentage change
                            if (percent != lastPercent) {
                                lastPercent = percent
                                val soFar = done
                                Bg.main.post {
                                    if (percent >= 0) { bar.isIndeterminate = false; bar.progress = percent }
                                    label.text = Ui.size(a, soFar) + if (percent >= 0) " · $percent %" else ""
                                }
                            }
                        }
                    }
                }
                out
            } catch (t: Throwable) {
                null
            }
        }) { apk ->
            Ui.close(dlg)
            if (apk == null) { Ui.toast(a, "Téléchargement interrompu, réessayez"); return@run }
            try {
                // L'installateur d'Android n'a pas le droit de lire notre dossier : le FileProvider lui prête le fichier
                val uri = FileProvider.getUriForFile(a, a.packageName + ".files", apk)
                a.startActivity(Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (t: Throwable) {
                Ui.toast(a, "Impossible de lancer l'installation")
            }
        }
    }
}
