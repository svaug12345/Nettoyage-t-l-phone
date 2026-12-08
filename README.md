# Coup de balai

Appli Android perso pour faire de la place sur le téléphone, sans pub et sans rien envoyer sur Internet.
Inspirée de Files by Google (suggestions de nettoyage, corbeille), SD Maid SE / DiskUsage (explorateur par poids, doublons)
et des applis de tri par glissement (Tri express).

## Ce qu'elle fait
- **Accueil** : jauge de stockage, répartition par type, suggestions triées par place à gagner
- **Suggestions** : doublons, gros fichiers, vidéos, captures d'écran, WhatsApp et messageries, vieux téléchargements, APK, fichiers temporaires, photos
- **Tri express** : une photo à la fois, glisser à gauche = supprimer, à droite = garder
- **Explorer** : les dossiers du plus lourd au plus léger
- **Applications** : les plus lourdes ou les plus oubliées, désinstallation, raccourci vers « Vider le cache »
- **Corbeille** : tout ce qui est supprimé y reste 30 jours ; la vider libère réellement la place

## Comment c'est construit
Kotlin natif, écrans construits en code (pas de XML de mise en page), même organisation que Livres audio.

| Fichier | Rôle |
|---|---|
| `Model.kt` | Types de fichiers, catégories de nettoyage |
| `Scanner.kt` | Analyse du stockage, doublons, arbre des dossiers |
| `Trash.kt` | Corbeille (déplacer, restaurer, vider) |
| `Ui.kt` | Outils d'affichage communs, vignettes, panneau « après suppression » |
| `MainActivity.kt` | Accueil (jauge, suggestions, outils) |
| `FilesActivity.kt` | Liste / grille d'une catégorie |
| `DupsActivity.kt` | Doublons : une copie gardée par groupe |
| `Updates.kt` | Recherche, téléchargement et installation des mises à jour |
| `SwipeActivity.kt` | Tri express |
| `ExplorerActivity.kt` | Explorateur par poids |
| `AppsActivity.kt` | Applications |
| `TrashActivity.kt` | Corbeille |

## Mise à jour
À chaque push sur `main`, GitHub Actions compile l'APK et le publie dans **Releases**.
Penser à augmenter `versionCode` et `versionName` dans `app/build.gradle.kts`.

## Limites connues
- Android interdit de lire `Android/data` et de vider le cache des autres applis : l'écran Applications renvoie vers le réglage Android.
- L'autorisation « accès à tous les fichiers » est très encadrée par Google Play : appli prévue pour une installation par APK.
