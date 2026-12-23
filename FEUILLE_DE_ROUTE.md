# Feuille de route : version 2.3.0 (branche `labo`)

Rien n'est publié : `main` et `dev` n'ont pas bougé. Pour chaque point, tu as l'endroit où le voir en jeu.

## 1. Pour les débutants

| Nouveau | Où le voir |
|---|---|
| Écran de bienvenue tant qu'aucun sack n'est lu, avec les étapes à suivre | Vendre, Fabriquer, Farmer |
| Guide : mots du marché (BZ, AH, BIN, taxe), signes du mod, raccourcis | Réglages > Guide |
| Mod en anglais. La langue suit celle de Minecraft pour un nouveau joueur, tu restes en français | Réglages > Affichage |
| Chargement : des cases grises à la place d'une page vide | À l'ouverture, avant l'arrivée des prix |

## 2. Noms et phrases

| Avant | Maintenant |
|---|---|
| Crafts | Fabriquer |
| À farmer | Farmer |
| Épingles, Épingler | Suivis, Suivre |
| Blacklister, Blacklist | Masquer, Masqués |
| Commandes | Guide |
| Ouverture | Affichage |
| Achat instantané, vente instantanée | Achat direct, vente directe |
| Marge ordre à ordre | Acheter puis revendre |

Chaque page explique ce qu'elle montre, juste sous son titre : « 27 items à faire avec ce que tu as dans tes sacks, +46 M si tu fais tout ». Survole un onglet pour voir à quoi il sert.

Environ 90 phrases raccourcies. Règle suivie : une idée par phrase, le verbe d'abord, pas de jargon.

Exemple :
- Avant : « Crée un ordre de vente au Bazaar : tu gagnes 7,2% de plus qu'en vendant tout de suite, mais compte 9 h. »
- Maintenant : « Mets un ordre de vente au Bazaar. Tu gagnes 7,2% de plus, compte 9 h. »

## 3. Réglages

- **Affichage** : langue, taille du menu (compact, normal, grand), opacité du fond, lumière qui suit la souris, son de clic, passer l'accueil, mode léger, compteur de farm.
- **Conseils** : taxe, slots de forge, durée de forge, temps de vente, gain minimum, petits montants, crafts AH pas encore mesurés.
- **Notifications** : 5 sons, volume, seuil de hausse, seuil de baisse.
- **HUD** : les fenêtres s'alignent quand tu les déplaces, un bouton les remet au départ.

## 4. Pendant que tu joues

- **Compteur de farm** : gain total et gain par heure. Les pauses ne comptent pas. Éteint au départ, à activer dans Affichage.
- **Notifications** : image de l'item et titre plus clair (« Enchanted Coal en hausse, +24% »).
- **Suivi à l'écran** : image de chaque ressource, quantité en vert quand tu as tout.

## 5. Prix suspects

- Deux niveaux : **suspect** (losange orange) et **à surveiller**.
- Un bandeau dans la fiche explique pourquoi.
- Sur tes sacks : 5 ou 6 crafts marqués suspects, au lieu de 18 sur 21 avant.

## 6. Design et animations

- La pastille glisse d'un onglet à l'autre, et aussi dans les réglages, les sacks et les filtres.
- Les pages et les infobulles arrivent en fondu.
- Les courbes de prix ont un dégradé et un point sur la valeur survolée.
- Les infobulles des réglages ne s'affichent plus si le texte est déjà visible en entier.

## 7. Raccourcis

- **Tab** et **Maj + Tab** : onglet suivant ou précédent.
- **Clic droit > Copier le prix** : colle-le dans le jeu quand tu mets en vente.

## 8. Bugs corrigés

- La durée de forge comptait toujours 7 slots, même si tu en avais réglé moins.
- Beaucoup trop d'items étaient marqués suspects.

## 9. Ce que je n'ai pas touché

Le calcul des crafts (jamais à perte), la lecture des sacks, la grille de Vendre, le tableau de Prix, le logo et l'écran d'accueil.

## 10. À vérifier par toi

1. Le mod sur le vrai Hypixel avec ton modpack. Je n'ai testé que dans un monde solo, avec tes vrais sacks et les vrais prix.
2. Les 5 sons, à l'oreille.
3. Le compteur de farm pendant une vraie session.
4. Le silence en donjon.
5. L'anglais, relu par un joueur anglophone avant la sortie.

## 11. Idées pour la suite

- Récapitulatif de fin de session : ce que tu as gagné, farmé et vendu.
- Page Modrinth : textes et captures dans les deux langues.
- Confirmer les règles d'Hypixel sur les mods avant la sortie publique.

## Revenir en arrière

Chaque lot est un commit séparé sur `labo`. Dis-moi ce que tu n'aimes pas, je retire seulement ça.
