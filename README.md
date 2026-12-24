# Sky Wall Street (SWS) 1.0.0 (Fabric 26.2, Java 25)

Mod client Hypixel SkyBlock : lit tes sacks, dit quoi vendre / crafter / forger / farmer (jamais a perte), previent quand un prix monte,
et signale les prix suspects (manipulation possible).

Sky Wall Street n'est ni affilie a Hypixel, ni approuve par Hypixel. Il ne joue jamais a ta place : il n'envoie une commande que quand tu cliques.
Hypixel ne garantit aucun mod : comme pour tous les autres, tu l'utilises a tes risques.

## Build (Windows)
    set JAVA_HOME=C:\java\jdk-25.0.5.1+2
    set PATH=%JAVA_HOME%\bin;%PATH%
    gradlew build
Le jar est dans `build\libs\SkyWallStreet.jar`. Mets-le dans `.minecraft\mods` (ou le dossier mods de ton modpack).

## Interface (`/sws`)
`/sws` ouvre l'ecran d'accueil : clique sur le logo pour entrer (Echap pour fermer). Les onglets sont en haut.
- Vendre : tes items ranges par sack ("Hors des sacks" = inventaire, ender chest, backpacks), le total, et en bas quoi faire de l'item choisi.
  Le detail dit quoi faire, combien tu recois et montre la courbe de prix ; l'endroit ou l'item est range est ecrit sous son nom.
- Fabriquer : ce que tu peux fabriquer tout de suite. Grille pleine page (tous, a la main, forge). Un clic deplie
  les etapes a droite : ce que tu mets, une fleche, ce que tu obtiens. Croix ou nouveau clic : le volet se referme. Clic sur un resultat : sa recette dans le jeu.
- Farmer : nombre de crafts, tableau Il faut / Tu as / Reste (ce qui manque en premier), puis ce qu'il faudra fabriquer.
  Recherche : tape un item (« Mit ») et choisis une suggestion pour voir comment le fabriquer et tout ce qu'on peut fabriquer avec, du plus gros profit au plus petit.
- Prix : hausses, baisses et courbes. Suivis : tes items suivis et leur etape en cours.
- Reglages : une colonne a gauche mene a Sacks (contenu lu, rangements, ce qu'il reste a ouvrir), Notifications, Historique,
  HUD (position, taille et opacite des fenetres), Affichage (taille du menu, opacite, mode leger), Conseils (taxe, forge, limites), Guide et Credits (auteur, sources des donnees, licences).
Clic droit sur un item : suivre, masquer, crafts possibles, copier le prix, ouvrir au Bazaar, alerte de prix.
Touche Y (reglable dans les controles de Minecraft) : ouvre le mod, comme `/sws`.
Bouton "Trier", "Cacher les suspects", recherche et "Masquer" dans les onglets qui en ont besoin. Losange orange = prix suspect.
Le fond du menu est un peu transparent et glisse avec la souris ; textes, items et boutons ne bougent pas.
Texte et images d'items ont la meme taille et la meme nettete quel que soit le "GUI Scale" de Minecraft.

Clavier : tape une lettre pour chercher, fleches = item suivant ou precedent dans un volet ou un detail, Tab = onglet suivant.
Echap ferme le mod. Il rouvre exactement ou tu l'as laisse (onglet, item, detail, defilement), meme apres un redemarrage du jeu.
La recherche, elle, se vide quand tu changes d'onglet ou fermes le mod.

### Suivre un craft
"Suivre a l'ecran" (Fabriquer ou Farmer) affiche l'etape en cours pendant que tu joues. Elle avance toute seule des que tu possedes
ce qu'elle demande : ressources reunies, puis chaque craft ou forge, jusqu'au resultat.

### Ender chest et backpacks
Tape /storage puis ouvre chaque page et chaque backpack une fois : le mod retient ce qu'ils contiennent, quel que soit leur nombre,
et relit a chaque ouverture. L'inventaire est suivi en direct. L'equipement ameliore ou "Soulbound" n'est jamais compte.

## Commandes
- `/sws` : ouvre le mod. Tout le reste se fait dans les onglets.
- `/sws hud` : regle les fenetres affichees a l'ecran.
- `/sws tax [pct]` : voir ou fixer ta taxe Bazaar · `/sws config [cle valeur]` : reglages avances

Pour chercher un bug (absentes du guide en jeu) :
- `/sws icons` : essaie les icones du resource pack Hypixel (si tout devient violet/noir, retape la commande)
- `/sws dump` puis ouvre 3 menus de sack : ecrit `config/SkyWallStreet/dump.txt` (pour calibrer la lecture des sacks)

## Donnees
Recettes (craft + forge) : NotEnoughUpdates-REPO, verifie via son dernier commit et recoupe avec la liste officielle Hypixel
`/v2/resources/skyblock/items`. Un decraft (1 bloc = 9 lingots) compte comme un vrai craft. Recettes impossibles ecartees.
Prix : API Bazaar (sell orders + volume/jour) et lowest BIN (+ ventes/jour observees pendant que tu joues,
sur 7 jours, a partir de 6 h de jeu). Courbes : uniquement les mesures du mod, gardees sur disque ; un trait pale = jeu ferme. Prix "normal" = moyenne glissante 24 h gardee sur disque.

## Nouveautes 1.0.0
**Première version officielle de Sky Wall Street**
- Même contenu que la 2.3.0. Le numéro repart à 1.0.0 : les versions 2.x étaient les versions d'essai.
- Le fichier s'appelle maintenant `SkyWallStreet.jar`.
- **Important : supprime l'ancien fichier `skyflip-….jar` de ton dossier mods.** S'il reste, Minecraft peut lancer l'ancienne version.
- Le dossier de réglages devient `config/SkyWallStreet`. Tes réglages, tes sacks et tes suivis y passent tout seuls.
- Corrigé : avec un shader, les items du menu étaient sombres et affichés de dos.
- Corrigé : avec le jeu en anglais, des bouts de texte restaient en français (« Livre », « par item », historique des notifications...).

## Nouveautes 2.3.0
**Tous les crafts d'un item**
- Farmer : cherche n'importe quel item du jeu. Une matière première montre tous les crafts faits avec, un item fini montre comment le fabriquer.
- Du plus gros profit au plus petit. Les prix suspects et les pertes sont rangés à part.
- Le suivi à l'écran montre toutes les ressources, sans « et 1 autre ».
- Clic droit sur un item, partout : « Crafts possibles ».
- Suis un craft : il passe dans Fabriquer quand tu as tout, puis dans Vendre quand il est fait.
- Fabriquer montre aussi tes autres crafts rentables. Si les mêmes ressources rapportent plus ailleurs, il te le dit.
- Base de recettes revérifiée : pets et décrafts (1 bloc = 9 lingots) ajoutés.

**Des crafts plus surs**
- Le stock est partage entre tous les crafts d'un coup : une ressource rare va la ou elle rapporte le plus.
- Un craft est calcule au prix habituel quand le prix du moment est plus haut. A l'AH, le mod regarde aussi ce que les joueurs paient vraiment.
- Un ingredient achete a l'AH est compte offre par offre, et seulement s'il y en a assez en vente.
- La fiche d'un item (Prix) donne le temps pour le vendre.
**Farmer te dit quoi faire en premier**
- Pour chaque ressource de tes sacks, le craft le plus rentable passe devant.
- Une section « Facile pour débuter » : un seul craft, sans forge, avec une collection de bas niveau.
- La fiche dit pourquoi : « Le plus rentable avec tes Griffin Feather ».
- Quand tu as tout farmé, le craft passe tout seul dans Fabriquer.
- Un joueur avec peu d'items voit aussi des crafts : le profit minimum s'adapte à ses sacks.

**L'essentiel sur les pages, le détail au clic**
- « Crafts » devient « Fabriquer », « À farmer » devient « Farmer », « Épingles » devient « Suivis ».
- Moins de texte partout, avec les mots du jeu : Sell order, Insta-sell, Buy order, Insta-buy.
- Vendre : ce que tu reçois, le conseil et le craft qui rapporte plus sont sur une seule ligne.
- Réglages : seules les options pas évidentes ont une explication.
- Un écran de bienvenue explique comment faire lire tes sacks.

**Pendant que tu joues**
- Les suivis avancent tout seuls : À farmer, À fabriquer, À forger.
- Seul ce que tu suis dans Farmer s'affiche à l'écran. Un bouton permet de suivre un craft sans l'afficher.
- Suivis : chaque catégorie se replie et se déplie.
- HUD : l'éditeur montre tes vraies fenêtres. Chaque craft suivi a sa place, sa taille et son opacité (un point à glisser).
- `/sws hud` ouvre l'éditeur directement.
- La molette agrandit une fenêtre, elles s'alignent quand tu les déplaces.

**Sacks et rangements verrouillés**
- Un sack, un Ender Chest ou un backpack se verrouille (bouton ou clic droit). Son contenu ne compte plus pour vendre ou fabriquer. Le même item rangé ailleurs compte toujours.

**Prix**
- Une seule liste qui défile, ouverte sur le Bazaar. Deux catégories : ce qui monte chez toi, et tout le marché. Elles se replient.

**Items masqués**
- Fabriquer et Farmer ont le même bouton « Masqués » que Vendre.

**Première ouverture**
- Le mod s'ouvre une seule fois sur le Guide : sacks, rangements, taxe Bazaar chez Elizabeth.

**Réglages**
- Le mod suit la langue de Minecraft (français ou anglais).
- Affichage : taille du menu, opacité du fond (un point à glisser), son des clics, mode léger.
- Conseils : taxe, slots de forge, temps de forge, temps de vente, profit minimum.
- Notifications : 5 sons, volume, seuils de hausse et de baisse, et « Tout désactiver ». L'historique garde les 50 dernières.

**Corrigé**
- La durée de forge comptait toujours 7 slots, même si tu en avais moins.
- Trop d'items étaient marqués suspects. Seuls les vrais doutes le sont encore.
- Farmer pouvait afficher une quantité choisie à perte.

## Nouveautes 2.2.0
**Plus rapide à utiliser**
- Une touche ouvre le mod (Y par défaut, réglable dans les contrôles de Minecraft).
- Clic droit sur un item : épingler, blacklister, ouvrir au Bazaar ou créer une alerte de prix.
- Option pour passer l'accueil.

**Mieux décider**
- Vendre : ce que ton stock a gagné ou perdu depuis ta dernière visite.
- Flèche de tendance à côté des prix du Bazaar, sur la dernière heure.
- Gain par heure de forge, et tri pour comparer un craft court et un craft long.
- À farmer : section « Presque prêt », quand il ne manque qu'un ingrédient.
- Épinglés : liste de courses qui regroupe tout ce qui manque pour tes crafts suivis, avec un bouton pour ouvrir l'item au Bazaar.
- Vendre : conseille un marchand (PNJ) quand il paie plus que le marché, pour une quantité transportable. Ce prix compte aussi dans les crafts, toujours sans perte.
- Tous les items du Bazaar et de l'AH ont un nom lisible : shards, livres (« Last Stand IV »), skins de pets.
- Auction House : un item avec un ajout de valeur (attributs, pièces de foreuse...) ne sert plus de prix de référence.
- Vendre, Crafts, À farmer et Prix : filtre Tous / BZ / AH. L'onglet Prix liste aussi toute l'Auction House (prix BIN le plus bas).

**Logo et icônes**
- Prix suspect : un losange orange remplace le triangle.
- Logo plus sobre : aplats mats et traits un peu irréguliers.

**Notifications**
- Alerte à un prix choisi, et alerte quand un item épinglé baisse.
- Silence pendant les donjons et les boss, et historique des 100 dernières notifications.

**Plus léger**
- Beaucoup moins de requêtes et de données téléchargées, rien hors d'Hypixel quand le menu est fermé, pause si Hypixel refuse.
- Calculs moins gourmands, et mode léger sans animations ni flou pour les petits PC.

## Nouveautes 2.1.0
**Nouvelle interface**
- Tout le menu est refait : noir, ardoise et ivoire, onglets en haut, jeu visible autour de la fenêtre.
- Texte lisse et images d'items nettes, à la même taille quel que soit le GUI Scale de Minecraft.
- Bouton Trier dans les onglets, à la place des champs minimum et maximum. Le choix est retenu.
- Clavier : tape pour chercher, Échap revient d'un cran, flèches pour passer d'un item à l'autre.
- Notifications et suivi à l'écran plus compacts.

**Crafts**
- Grille sur toute la page. Un clic déplie les étapes : ce que tu mets, ce que tu obtiens, dans l'ordre.
- Filtres « À la main » et « Forge », nombre d'étapes et durée de forge sur chaque craft.
- Les crafts en chaîne partent seulement de ce que tu possèdes vraiment, et toutes les étapes sont affichées.

**Suivre un craft**
- « Suivre à l'écran » affiche l'étape en cours pendant que tu joues. Elle avance toute seule.

**Vendre**
- Items rangés par sack, avec la valeur de chaque sack, et blacklist pour cacher ceux que tu gardes.
- Le détail dit quoi faire, combien tu reçois taxe déduite, et montre la courbe de prix.
- Un ordre de vente trop lent ou au prix non confirmé n'est plus compté dans la valeur.

**À farmer et Prix**
- À farmer : choix du nombre de crafts, ce qui manque en premier.
- Prix : les hausses suspectes ont leur propre section.

**Sacks et rangements**
- Inventaire, ender chest et backpacks sont comptés aussi : ouvre chaque page une fois depuis /storage.

## Nouveautes 2.0.1
Sacks :
- Gemstones Sack enfin lu (36 gemmes : Rough / Flawed / Fine), avec ou sans filtre de qualite dans le menu ; gemmes reconnues aussi dans le chat.
- Fishing, Lava Fishing et Trophy Fishing ne sont plus confondus ; tailles Beginner et Extra Large reconnues.
- Un item present dans deux sacks est mis a jour sur les deux cartes de la page Sacks. Vraie image de chaque sack.
Prix et gains :
- Derpy maire : taxe Bazaar et taxe de collecte AH x4 prises en compte automatiquement (API Hypixel).
- AH : une pile de plusieurs items est ramenee au prix d'UN item ; ventes par jour comptees sans trou ni doublon.
- Livres enchantes : leurs crafts ont maintenant un prix (ids du Bazaar).
- A farmer : temps de vente calcule pour le nombre de crafts affiche. Page Sacks : "Valeur" annonce le bon mode de vente.
- Alerte de hausse d'un item de l'AH : conseil et duree calcules pour l'AH.
Interface :
- Crafts / A farmer : panneau resserre en grande echelle d'interface (la recette et le tableau etaient vides), colonnes adaptees aux grands nombres.
- Nombre de crafts exact a partir de 1 000 (affichait x1). Selection toujours visible ; deux recettes du meme item se choisissent separement.
- Craft en chaine : un ingredient a crafter d'abord est en orange, plus en vert.
- Popup "Objectif atteint" : ne s'affichait jamais, corrige.
- Crafts / A farmer : le "!" de prix suspect est de nouveau lisible dans la liste.
Technique : nouvel essai toutes les 60 s si les recettes ne se chargent pas au lancement ; acces concurrents aux epingles et objectifs proteges.
Plus d'erreur "Invalid key 349" dans le log a l'ouverture du menu.

## Nouveautes 2.0.0
- Vendre : le resume sous le titre (total conseille / meilleur) est retire.
- Crafts et A farmer repenses en "liste + panneau" : a gauche la liste (une ligne par item, selection lumineuse),
  a droite le panneau de l'item choisi (clic = choisir ; le bouton du bas ouvre la fiche complete). Plus d'infobulle
  sur ces pages : le panneau montre deja tout.
- Crafts, "atelier" : icone x1,5 sur un piedestal lumineux, gain en grand ; la recette en schema : chaque ingredient
  (case, nom, quantite) relie par un trait a un bus qui converge vers la case du resultat ; chiffres cles en tuiles.
- A farmer, "fiche de collecte" : compteurs Ressources / Pretes / A recuperer, tableau Ressource - Il faut - Tu as -
  Reste (OK coche en vert quand c'est complet), puis gain et temps de vente. Plus aucune barre de progression.
  Dans la liste : "x / n ressources pretes" et une pastille "Pret" ou "-N".

## Nouveautes 1.9.9
- Crafts : carte "recette" : resultat, gain et nombre de crafts en haut ; en bas la recette en pastilles icone x quantite
  (contour rouge si un ingredient manque) puis fleche vers le resultat.
- A farmer : carte "objectif" : barre de progression globale (moyenne des ressources) avec %, puis une ligne par ressource
  (icone, tu as / il faut, mini-barre verte, repere orange la ou il manque).

## Nouveautes 1.9.8
- Page Sacks en direct : les changements du chat [Sacks] (farm, super craft...) mettent aussi a jour le contenu affiche de
  chaque sack. Avant, cette page gardait la quantite du dernier passage dans le menu (ex. Mithril 125 au lieu de 14 847,
  et inchange apres un super craft). Un nouvel item est range dans le sack nomme par le message ("Mining Sack").

## Nouveautes 1.9.7
- Sacks : un texte de survol present sur plusieurs morceaux du message [Sacks] n'est plus lu plusieurs fois
  (cause probable des quantites trop hautes en farmant).
- Mode debug : tous les autres messages du chat (Bazaar, crafts...) sont ecrits dans logs/latest.log avec leur survol
  (lignes "[SWS chat]"), pour ajouter leur suivi.

## Nouveautes 1.9.6
- Suivi des sacks sans doublons : un message [Sacks] (resume des ~30 dernieres secondes) n'est plus applique a un item
  relu dans le menu de son sack pendant cette periode (la quantite lue le contient deja ; avant, il etait compte deux fois).
  La duree est lue dans le message ("(Last 30s.)"). En mode debug, le nombre de changements ignores est affiche.

## Nouveautes 1.9.5
- Images des items : le resource pack Hypixel est detecte des qu'il est charge (namespace hypixel_skyblock), sans attendre
  l'ouverture d'un menu. Avant, au lancement, les items a modele Hypixel (gemmes brutes, Glacite, Umber, Tungsten, oeufs de
  goblin, appats...) s'affichaient en initiales ou avec une image vanilla fausse.
- Audit global des 9 360 items NEU (repo du 19/12/2026) avec le code du mod : 4 972 tetes (texture NEU), 2 931 items Minecraft,
  1 457 a modele Hypixel seul (image exacte uniquement avec le pack Hypixel), 1 id 1.8 non converti corrige (mob_spawner -> spawner).

## Nouveautes 1.9.4
- Filtres : valeur min et max deviennent des champs de saisie libre (k / m / b acceptes, valeur illisible = ancienne gardee),
  "Suspects" devient une case a cocher "Cacher suspects". Valeurs sauvegardees dans la config comme avant.
- Sacks : le contenu connu (sack.json) est maintenant ecrit ~10 s apres chaque changement (avant : toutes les 2 min et a la
  fermeture du jeu, ce qui pouvait perdre les donnees si le jeu etait arrete de force, ex. bouton Stop du launcher).

## Nouveautes 1.9.3
- Ecran d'accueil : la plongee au clic part du centre exact du logo (pivot fixe) ; en fin de zoom, fondu vers une teinte unie
  (#672B64) d'ou repart le fondu du menu.
- Menu, finitions : ombre portee et halo autour de la fenetre, fond en degrade (lueur en haut, bas plus profond), reflet sur l'arete,
  grand logo en filigrane derriere les items.
- Tuiles, cartes, lignes et boutons : ombre, reflet, survol anime (halo violet, contour qui s'eclaire, soulevement de 1 px).
- Colonne : degrade, onglets ranges en groupes (MARCHE / SUIVI / REGLAGES), surlignage de l'onglet actif qui glisse d'un onglet
  a l'autre, survol anime, version du mod en pied de colonne.
- En-tete : titre souligne, pastille du nombre d'items, pastille de fraicheur des prix avec point qui pulse.
- Transition de contenu (0,18 s, glissement + fondu) a chaque changement d'onglet ou de page ; liste deroulante qui se deroule.

## Nouveautes 1.9.2
- Zone des items refaite comme la maquette : coins arrondis partout (fenetre, tuiles, cartes, boutons), halo violet autour du cadre,
  titre de page agrandi.
- Filtres en listes deroulantes (chevron) au lieu du clic qui fait defiler ; recherche avec loupe, elle prend le reste de la ligne.
- Barre du bas : vue grille / liste a gauche (choix retenu), pages `<` `Page x/y` `>` au centre, "x cache(s) par ton filtre" a droite.
- Vue liste : une ligne par item (icone, nom, valeur, ingredients ou detail a droite), sur 2 colonnes si la place le permet.
- Colonne de gauche et logo inchanges.

## Nouveautes 1.9.1
- Menu encore plus petit : 63 % de la largeur, 76 % de la hauteur (taille d'une fenetre d'appli), minimum 420 x 260.

## Nouveautes 1.9.0
- Menu plus petit et centre : 78 % de la largeur, 80 % de la hauteur de l'ecran (plein ecran si l'ecran est petit).
  Moins d'items par page, le nombre de pages s'adapte tout seul (boutons < > ou fleches du clavier).

## Nouveautes 1.8.9
- Menu : plus de voile sombre autour du cadre (jeu floute visible), cadre et couleurs passes au violet.
  Vert / orange / rouge / bleu gardent leur sens.
- Logo SWS en haut de la colonne a la place du texte "SWS".
- Colonne retractable animee (0,2 s) : se replie apres le choix d'un onglet, le contenu s'elargit ; clic sur le logo pour la rouvrir.
- Icones d'onglets : lingot d'or (Prix), emeraude (Vendre), table de craft, pioche en diamant (A farmer), etiquette (Epingles),
  Sack of Sacks (Sacks, sinon bundle), Abiphone (Notifications, sinon cloche), tableau (HUD), bloc de commande (Commandes).
- Crafts : cartes larges sur 2 colonnes. A farmer : cartes hautes sur 3 colonnes, ingredients en bas. Coins arrondis, contour violet.

## Nouveautes 1.8.8
- Nouveau logo sur l'ecran d'accueil (ville sur ile flottante, PNG transparent 1199x1155, proportions gardees).
  Memes animations. La plongee au clic vise la zone violet fonce sous l'ile ; le fondu vers le mod part de sa couleur (#240C22).

## Nouveautes 1.8.7
- Ecran d'accueil, apres le clic : plus d'ecran noir. Des que la tour du logo remplit l'ecran, le mod s'ouvre avec un fondu
  adaptatif : il part de la couleur exacte de la tour (#261126), glisse vers le fond du mod puis se dissout (0,30 s).
  Recul avant le zoom 2 fois plus court. Zoom dans le logo inchange. Intro inchangee.
  Clic -> menu entierement visible : ~0,72 s (avant ~0,91 s, dont 0,46 s de noir).

## Nouveautes 1.8.6
- Ecran d'accueil : toutes les animations 1/3 plus rapides. Intro : 0,98 s (avant 1,3 s). Clic -> ouverture du mod : 0,53 s (avant 0,71 s).

## Nouveautes 1.8.5
- Ecran d'accueil : logo 2 fois plus petit (proportions gardees).
- Intro (1,3 s) : le logo jaillit du fond de l'ecran (perspective, traine de profondeur, rotation qui se redresse),
  impact (onde + micro-secousse), gonfle, se contracte d'un coup, rebond amorti.
- Clic : petit recul, puis la camera plonge dans la tour du logo (zoom tres accelere) jusqu'a remplir l'ecran,
  fondu au noir et le mod s'ouvre en fondu depuis le noir. Duree totale du clic a l'ouverture : 0,71 s.

## Nouveautes 1.8.4
- Nouvel ecran d'accueil : le logo SWS (PNG transparent, proportions gardees) apparait en fondu au centre, fond du jeu floute.
  Aucun texte ni bouton : clic sur le logo = fondu de sortie puis ouverture du mod. Leger zoom au survol.
  Fichier : `assets/skyflip/textures/gui/logo.png` (+ `.mcmeta` pour un lissage propre a l'affichage).

## Nouveautes 1.8.3
- Epingles : un objectif A farmer complete (tout est dans tes sacks) n'est plus "indisponible" : sa tuile Crafts s'affiche,
  en vert, "pret : Crafts", avec le detail du craft. Meme chose pour tout item epingle passe dans un autre onglet.

## Nouveautes 1.8.2
- Epingles : un item "indisponible" dit maintenant POURQUOI, avec les chiffres : passe dans un autre onglet (ex. Crafts),
  black list, pas de prix de vente, prix peu fiable (ecart), ventes AH inconnues ou trop rares, marche trop petit,
  ingredient sans prix, plus aucun ingredient dans tes sacks, perte ou gain sous le minimum aux prix actuels.

## Nouveautes 1.8.1
- Correctif compilation : la classe Fabric des commandes client s'appelle ClientCommands en 26.2 (plus ClientCommandManager).

## Nouveautes 1.8.0
- Crafts : les chaines faites UNIQUEMENT avec ce que tu as sont trouvees (1 ou 2 crafts intermediaires d'abord, meme s'ils ne
  sont pas rentables seuls ; ex. Sugar Cane -> Enchanted Sugar -> Enchanted Sugar Cane). Rien n'est achete ; le gain compte la valeur
  de vente de tout ce qui sort des sacks. La fiche montre les etapes dans l'ordre. Pas de forge dans une chaine.
- Commandes : /sws (et /flip) sont de vraies commandes du jeu (API commandes client Fabric) : reconnues, listees, Tab complete
  les sous-commandes, les pages, les noms d'items (/sws price ...) et les reglages (/sws config ...).
- Prix : l'age affiche est celui des donnees Hypixel (lastUpdated), plus celui de notre requete ; aucun faux point de courbe
  quand Hypixel n'a pas encore publie de nouveaux prix.

## Nouveautes 1.7.0
- Recettes : les crafts au format "recipes" de NEU sont enfin lus (841 items qui n'avaient QUE ce format : talismans, armures, sacks,
  minions, reliques...). 2873 recettes gardees au lieu d'environ 1800.
- Filtre decraft corrige : seuls les vrais decrafts (bloc -> 9 lingots, qui ont une recette inverse) sont retires. Les crafts qui donnent
  beaucoup (appats x16/x32, Amalgamated Crimsonite x40, cookies...) ne sont plus jetes par erreur.
- Sacks (chat) : un nom partage par deux items (Cactus / Builder's Cactus, Hay Bale, Apple, Brown Mushroom, Nether Star) donne
  maintenant l'item de sack. Verifie : les 702 items de sacks NEU retrouvent tous leur bon id.
- A farmer : le prerequis du craft ("Requires: Wolf Slayer 5"...) est affiche au survol et dans la fiche.
- HUD : changer le nombre de crafts d'un item suivi met a jour ses quantites ; le cout en coins d'une forge n'est plus une ligne
  du suivi (il empechait l'objectif d'etre atteint).
- Textes retires : "Trop gros a farmer ?...", "Badge = gain une fois fait...", "Survole une tuile..." (bas de page).

## Nouveautes 1.6.0
- Prix, courbes : l'historique SkyCofl est toujours actif (plus d'option, plus de `/sws history`).
  - Recente = uniquement ce que le mod a mesure depuis le lancement du jeu.
  - 24 h = SkyCofl, un point toutes les ~5 min. Semaine = SkyCofl, toutes les 2 h. Mois = SkyCofl, toutes les 2 h (recharge par tranches de 2 jours, la courbe se remplit en ~15 s).
  - Prolonge jusqu'a "maintenant" par tes mesures en direct. Plus de trous : la serie externe est continue, tous ses points sont relies.
- Mention "Prix fournis par SkyCofl" retiree de la fiche ; les sources sont listees en bas de l'onglet Commandes (provisoire, en attendant une rubrique Credits).

## Nouveautes 1.5.0
- HUD : la taille se regle en tirant un des 4 coins de la fenetre selectionnee : la fenetre ET le texte grandissent ou retrecissent ensemble
  (50 % a 250 %). Les reglages Texte, Reset et Terminer sont retires ; il reste Fond (opacite). Tout s'enregistre au relacher. Echap pour sortir.
- Notifications : "Temps des popups : [1,5] secondes" ; clique la case et tape le temps (0,5 a 30 s, virgule ou point, pave numerique accepte), Entree ou clic ailleurs pour valider.
- Vieux stock retire : onglet, commande `/sws stock`, notification et reglages associes.

## Nouveautes 1.4.0
- HUD : l'opacite ne regle plus que le FOND des fenetres (texte, bords et couleurs restent pleins). Peut descendre a 0 % (fond invisible).
- Editeur HUD : le panneau du bas est supprime. Clique une fenetre : ses reglages s'affichent juste a cote (Fond, Texte, Reset, Terminer).
  Taille du texte sans changer la largeur ; largeur reglee en tirant les poignees des bords gauche/droit. Clic dans le vide = deselection.
- Popups : animation plus douce (entree/sortie lissees, leger glissement, les popups suivants remontent sans saut).
- Flou de fond du menu reduit (environ 60 % de ton reglage, 5 -> 3) ; ton reglage est remis a la fermeture.

## Nouveautes 1.3.0
- HUD : taille et opacite reglables separement pour les popups et pour le suivi A farmer (editeur : clique un bloc, puis Taille / Opacite).
- Popups : pop in + fondu, 1,5 s affiches, pop out + fondu.

## Nouveautes 1.2.1
- Correction majeure du suivi des sacks : le survol du chat ajoute "(Events Sack, ...)" apres chaque nom ; il n'est plus lu comme faisant partie du nom (plus d'items "non reconnus", entrees/sorties suivies en direct).
- Epingler un item A farmer = suivi sur le HUD ; desepingler le retire.

## Nouveautes 1.2.0
- Sacks : noms des sacks rapproches de leurs menus (Large Mining Sack = Mining Sack), liste "a ouvrir" fiable (plus d'Ink Sac ni de Green Candy), pages multiples suivies (1/2, 2/2), Rune Sack lu (un item par niveau), contenu COMPLET au clic.
- HUD : l'editeur ne remplit plus l'ecran (le jeu et les autres HUD restent visibles).
- Moins de CPU : les pages ne sont reconstruites que si un sack a vraiment change.

## Nouveautes 1.1.0
- Onglet Epingles : bouton Epingler dans la fiche (Vendre, Crafts, A farmer, Prix). A farmer : "Suivre sur le HUD" = progression des ingredients a l'ecran (vert quand complet).
- HUD : popups fixes a 1,5 s, editeur transparent (deux blocs a placer : notifications et suivi A farmer), enregistrement corrige.
- Prix : historique externe SkyCofl optionnel (OFF par defaut, charge uniquement a l'ouverture d'une fiche). Usage commercial : voir leurs conditions.
- Sacks : plus d'item "non reconnu" (id lu dans l'item, nom -> id appris) ; sacks jamais ouverts listes ; check.txt les liste aussi.

## Nouveautes 1.0.0 (ancien essai)
- Commande : `/sws` (partout). Nom : Sky Wall Street.
- Notifications en popup a l'ecran (onglet Notifications : cases a cocher par type) ; onglet HUD : glisse le popup ou tu veux, taille et duree.
- Prix : tout le Bazaar, clic sur un item = fiche + courbes (Recente / 24 h / Semaine / Mois). Les courbes se remplissent au fil du temps (le mois demande un mois de jeu).
- Vendre : ligne de total retiree. A farmer : "1 craft" retire des tuiles. "Vente estimee" partout.
- `/sws check` compare au jeu (les lignes de "Sell Sacks Now" sont avant taxe) et ecrit check.txt.

## Nouveautes 0.10.0
- Taxe Bazaar propre a chaque joueur : le mod la lit tout seul dans le menu Elizabeth > Bazaar Flipper ("Your Tax Rate"), ou `/sws tax 1.125`. Par defaut 1,25 % (la plus haute, donc prudente).
- `/sws check` : compare les prix du mod a "Sell Sacks Now" du jeu (ouvre /sacks avant). Ecarts par item, quantites, total.
- Insta-sell : seules les unites que le carnet absorbe sont comptees (le jeu dit "pas assez d'ordres" sinon) ; signale dans l'onglet Vendre.
- Prix de vente Bazaar arrondis au pas de 0,1.

## Nouveautes 0.9.0
- Barre de recherche (boutons "Recherche" en haut) sur Vendre, Crafts, A farmer et Prix : clique, tape, Entree. Ou `/sws search <texte>`.
- Insta-sell : le total mange maintenant le carnet d'ordres niveau par niveau (avant : tout au meilleur prix). Total de l'onglet Vendre = tous les items Bazaar.
- Taxe AH : collecte 1 % plafonnee pour ne pas passer sous 1M. Taxe Bazaar 1,25 % a la vente seulement (reglable : `/sws config bzTax 0.01`).
- BIN rafraichis toutes les 2 min ; Bazaar toutes les 20 s.
- Crafts : textes en trop retires. A farmer : etape "Farmer/Acheter", bouton Auto retire (re-cliquer le choix actif revient a l'auto).

## Nouveautes 0.8.0
- Survol = l'essentiel (resume court). Clic = vue detaillee avec schema (ingredients -> resultat), etapes avec fleches, 2 colonnes sur grand ecran.
- A farmer : les presets de crafts au-dessus du max disparaissent ; le max est sur le bouton ("Max : 8").
- Palette simplifiee : libelle gris, valeur blanche, vert = gain/possede, orange = manque/attention, bleu = titres, rouge = pertes seulement.

## Nouveautes 0.7.0
- Page **Prix** : retour a la liste (colonnes Item / Quantite / Obtention -> maintenant / Evolution), avertissement `[!] ATTENTION PRIX SUSPECT` sous chaque ligne douteuse ; le ping chat de hausse l'affiche aussi.
- Page **A farmer** : plan deroule etape par etape (Il te manque N X, acheter/farmer, crafter, forger avec duree), section "Chaines longues". Clique sur une tuile pour lire tout le detail.
- Page **Crafts** : nombres exacts (1 234 567), pourcentage de gain, "rentable a partir de N crafts".
- Icones : les vrais items vus dans tes sacks/coffres sont captures et affiches ; sinon tuile coloree par rarete (plus de "pages blanches"). `/sws icons` donne le diagnostic.

## Nouveautes 0.7.0
- Prix : retour au format d'avant (3 sections, memes colonnes/couleurs). Seul ajout : un petit "!" rouge devant l'item douteux ; survole la ligne pour la raison.
- A farmer : une tuile = un item final a atteindre ; le popup liste ce qu'il te manque, ce qui vient du sac, puis les etapes. Seuls les items dont tu as deja des ingredients dans le sac sont proposes. Black list : clique une tuile -> "Mettre en black list" ; section "Black list" pour les retirer.
- Crafts : popup forge simplifie (duree par item + tout forger sur tous les slots, gain net, gain par craft en couleur, prix plancher).
- Icones : tetes NEU (textures) pour ~5000 items + vrais items captes dans tes menus.

## Nouveautes 0.7.0
- Le mod s'appelle **Sky Wall Street (SWS)**. `/sws` (ou `/sws`) ouvre un ecran d'accueil anime : clique sur la carte pour entrer. La page Accueil est supprimee.
- A farmer : quantites petites et rentabilite ("rentable a partir de N crafts"), icones d'items dans les popups, "sell order" ou "BIN" selon l'item.
- Crafts : ligne Duree = temps par item + temps pour tout forger avec 7 slots.

## Nouveautes 0.7.0
- A farmer : nombre de crafts au choix (clique sur la tuile : 1 5 10 15 30 50 100, -, +, Max, Auto), "Potentiel gain total" en bas de la liste des manques.
- Prix : colonnes plus claires, bouton x pour masquer un item (+ dans la section Black list pour le remettre), prix min/max (boutons ou `/sws min prix 5k`), bouton Suspects.
- Icones : les items a modele Hypixel s'affichent avec leur vraie image des que le pack du serveur est detecte.
- Accueil : fondu d'apparition + animation d'entree (zoom + fondu) vers le mod.
