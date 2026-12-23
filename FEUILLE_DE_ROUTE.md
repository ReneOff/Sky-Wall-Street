# Récap de la nuit : version 2.3.0 (branche `labo`)

`main` et `dev` n'ont pas bougé. Rien n'est publié.

## 1. Tes demandes, à vérifier en jeu

| Ta demande | Ce qui a changé | Où regarder |
|---|---|---|
| Langue de Minecraft | Le mod la suit. Le réglage a disparu | Options de Minecraft |
| Lumière de la souris | Réglage retiré, l'effet reste. Mode léger le coupe | Affichage |
| Trop de descriptions | Il en reste 4 : alerte de prix, mode léger, compteur de farm, crafts AH risqués. Plus une pour ta touche | Réglages |
| « Crafts AH pas encore mesurés » | « Montrer les crafts AH risqués. On ne sait pas s'ils se vendent vite. » | Conseils |
| Guide | Sell order, Insta-sell, Buy order, Insta-buy, puis les signes et les raccourcis | Guide |
| Crédits | ReneOff et Nixtyyy, liens cliquables | Crédits |
| Le HUD avance tout seul ? | Oui : À farmer, À fabriquer, À forger. Un craft tout farmé passe de Farmer à Fabriquer | Suivre un craft à l'écran |
| Panneau d'opacité trop gros | Petite barre « Fond 90 % ». La molette agrandit la fenêtre | HUD |
| Prix et Fabriquer | Phrases sous les titres retirées ou raccourcies, plus de total « si tu fais tout » | Prix, Fabriquer |
| Farmer | Refait, voir plus bas | Farmer |
| Prix suspect | Une raison courte : « Prix habituel : 306,2 k » | Survole un losange orange |
| Vendre | « Tu reçois » sans parler de taxe, « Conseil » au-dessus du craft, « de profit » | Bande du bas |

## 2. Farmer

- **Le plus rentable avec chaque ressource** : un craft par ressource, le meilleur d'abord.
- **Facile pour débuter** : un seul craft, sans forge, collection de niveau V au plus. Avec tes sacks, cette section est vide : le meilleur craft est déjà simple, ou aucun craft simple n'existe.
- **Autres crafts possibles** : repliés.
- Un prix suspect n'est jamais proposé en premier.
- La quantité conseillée s'arrête quand ce qui manque vaudrait plus que ce que tu as déjà.
- Fabriquer et Farmer comptent chacun tout ton stock. Si les deux utilisent la même ressource, il faut choisir : compare leurs profits.
- Le profit minimum s'adapte à la valeur des sacks (100 à 5 000 coins). Avant, un débutant ne voyait aucun craft.

## 3. Ce que j'ai corrigé en plus

- Une quantité choisie dans Farmer pouvait afficher un craft à perte. Le mod reprend maintenant la quantité conseillée.
- « Rentable à partir de » donnait un chiffre faux. Ligne retirée.
- « Profit par craft » ne correspondait pas toujours au total. Corrigé.
- Affichage et Conseils prennent toute la largeur, sans panneau vide à droite.
- « Prix en direct » remplace le compteur de secondes. L'âge des prix s'affiche s'ils ont plus de 90 s.
- Textes secondaires un peu plus sombres. Un seul bouton clair par page, celui de l'action principale.

## 4. À vérifier par toi

1. Le vrai Hypixel avec ton modpack. J'ai testé en monde solo, avec tes vrais sacks et les vrais prix.
2. Le passage de Farmer à Fabriquer pendant un vrai farm.
3. Les 5 sons, à l'oreille.
4. Les liens des Crédits. Je n'ai pas ouvert le navigateur.
5. L'anglais, relu par un joueur anglophone.

## 5. Plugins et agents

Aucun plugin ajouté.

## 6. Études suivies

- [Hiérarchie visuelle](https://www.nngroup.com/articles/visual-hierarchy-ux-definition/) : 3 niveaux de contraste au plus, 2 éléments forts au plus.
- [Détail à la demande](https://www.nngroup.com/articles/progressive-disclosure/) : l'essentiel d'abord, 2 niveaux au plus.
- [Ce que les gens lisent](https://www.nngroup.com/articles/how-little-do-users-read/) : environ 20 % du texte.
- [Écrire pour une interface, Apple](https://developer.apple.com/design/human-interface-guidelines/writing) : expliquer seulement si le nom ne suffit pas.

## 7. Revenir en arrière

Chaque lot est un commit séparé sur `labo` : je peux en retirer un seul. La version de `main` (2.2.0) est intacte.
