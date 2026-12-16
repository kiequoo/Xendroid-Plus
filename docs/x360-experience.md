# Xbox 360 Experience

An optional dashboard that takes the library's place and recreates the Xbox 360 dashboard as it
looked after the fall 2012 update (the last "Metro" dashboard). It is off by default. To turn it
on, go to **Settings → Interface → Interface style** (the space on the side and bottom bars now opens
the **Multiplayer** hub). The dashboard opens at once. While it is on there is no side bar (the 2012
dashboard had none): the **standard interface** tile on the dashboard's settings channel (or the
Xbox Guide menu with a controller) turns it off, with Undo. The choice is kept between sessions
(`ui_look` preferences, key `x360_experience`). With it off, the app is as before.

While it is on, **every screen of the app takes the 2012 look**, not only the dashboard: Settings,
the game sheet, profiles, content, controls, drivers, dialogs and the in-game menu (see
[Every screen](#every-screen)).

## What it recreates

- **Channels across the top**, lowercase, with the current one in white and the others in
  grey (any name goes white while it is hovered, by the selection or a pointer): `search · home · social · games · apps · settings`. Search sits left of home, where Bing was;
  games comes right after home and social, as in the 2012 order. TV, movies and music have no
  counterpart here and are left out.
- **The 2012 grid**: three tiles high and five wide (2011 had two by four), with a large tile on
  the left of the main channels and square, wide and tall tiles beside it. Laid out on a 1280×720
  reference canvas and scaled, so a 16:9 picture keeps the console's proportions; wider phones get
  a centred picture, portrait lays the same grid on its side.
- **The next page peeks in**: as on the console, the first column of the next channel's tiles shows at the
  right edge of every page and the last column of the one before it at the left, so the row of channels reads as
  one strip. They lie far back: smaller (0.7 of their size) and dim, growing and brightening as the page slides
  in. A page slides by the width of its tiles, not of the screen, which is what leaves the next one's
  edge showing; the tiles of a page still trail a little behind it as it slides. The one exception is the search
  page, which does not peek in at the left of home: it slides the whole way off, so only social shows beside home.
- **Tiles**: flat green with a white glyph and a lowercase label, or a game's art with its title.
  The selected tile grows to 1.08×, lifts on a shadow, gets a white frame, a quick flash and a
  sheen in its corner. The player on the social page has no tile: the selection lifts the avatar itself (below).
- **A dark theme**: a charcoal gradient falling to near black, a faint light from the upper left,
  the player's name, line and picture in the top right corner of every channel. The picture is the one
  set in the profile's own screen (a green tile with a person until there is one); it is the same in the
  Guide, and the name and picture are read again each time the
  dashboard comes back in front, so a renamed profile or a new picture shows at once.
- **Motion**: channels slide with a long settle and their columns trail slightly (parallax); the
  tiles fly in column by column when the dashboard appears; drilling into "my games & apps" zooms
  through, coming back settles the dashboard behind it.
- **Home** fills the grid with nine tiles, as the 2012 home did: the game you were playing in the
  big window at the top left, where the disc tile was; **my pins** and **recent** under it (the
  update renamed Quickplay to Recent and put My Pins just below that window); and beside it, where
  the console ran its five promotions and its Kinect tile, one of your games in a big spotlight (a
  different one each day), "my games & apps", three more of your games and updates & DLC. A short
  library leaves the app's own tiles (game folders, controller test, content) in the game slots.
- **Every channel full**: the 2012 update fitted nine to twelve tiles on each channel, so games,
  apps and settings use all five columns too (games is the exception, laid out as that page was; see its row below). Social is laid out as the console's social page was:
  three green tiles stacked down the left, the player standing on the rest of the page with no tile round
  them: name and line at the top left, the nine games played last under them (where the console showed the
  nine latest achievements).
- **Startup**: when the experience opens (each app start, and when it is turned on), streaks of
  green light cross a dark screen, meet in a line and the app's mark rises out of the glow before
  the tiles fly in. Any button or a tap skips it.
- **Sign in or out**: when the startup ends (once per app start, and when the experience is turned on) the
  console's sign-in page opens, with no sight of the dashboard in between (the startup fades out onto the page's
  floor, and the profiles are read while it plays), set out as it was: **sign in or out** and **Choose your profile** at the top right
  over a dark studio floor, and the profiles standing in a row on it, each as its own avatar (the plain figure for a
  profile that has none) with its picture, its name written to the right of it, and under the name a line with the library's games and how long that profile has
  played. Nothing is written about who is signed in; choosing a profile writes a green **SIGNING IN** under its picture, with dots going after it
  until the page has faded. The one
  selected floats, its writing rising with it; on a landscape screen the next profile stands half out of view at the
  right edge. The avatars use only a few of the console's animations here: the one selected does **Zing!** and ends
  floating, its last frame held for as long as it stays selected; the others are asleep (**Zzzzzzzzzz**, going
  round), and the one the selection leaves does **Boing!**, dropping out of its float (quickened, and cut as it lands), and
  is asleep again in about a second (one that was never selected just falls asleep); and the one chosen does **Check me out!** before the
  page goes on, quickened and as far as its pose with the arms out (a bit under 3 s of the console's 6.7), the pad and
  the taps waiting until it is done (an avatar file without one of these
  animations does not do it: the sleepers stand, a selected one lives its usual life, a chosen one goes straight on).
  The nap belongs to this page only: on the social page the avatar never dozes off. Landscape shows three profiles in full and portrait two; with more, the row slides with the
  selection and an arrow shows at the left once it has moved. A (or a tap on the one selected) signs that profile in
  as player 1 and goes on; B (or Back) keeps who is signed in. A profile with no avatar of its own is asked first, in a
  sheet: **Import avatar** (choose the .glb file), **Continue** (sign in with the plain figure) or **How to get an
  avatar** (the steps below); B leaves the sheet and the profile stays signed out. The Guide's profile tab has the same page as
  **sign in or out**, to change who plays later (a notice follows when it changed). The page is left out at the start
  when the profiles cannot be read. It is the app's own list of profiles, the same one the profile screen manages:
  signing in here is the same as choosing a profile there. The app has no gamerscore, so none is shown under the
  name; with a picture of your own as the background, that picture stays behind the page.
- **Sign-in notice**: right after the picker (once per app start, and when the experience is turned
  on) a closed ring holding the app's mark slides up from the bottom edge while a green sweep goes round
  it, then a charcoal pill opens out from it and the player's name reads "signed in". The ball in the
  ring changes while the name reads: the ball goes black and the app's mark gives way to a flat white upright
  game console, then the mark comes back. After a few seconds the name goes, the pill closes round the ring again and the ring
  slides down. It has the sign-in sound. Drawn in code in the console notice's greys (a flat pill with a faint pale glow, a dark
  ring in four grey quarters with the sweep settling on the player's own, and a silver ball), placed
  at the bottom centre as the console's was, with none of its art.
- **Sounds** (on by default; Settings → Interface → Xbox 360 Experience sounds, or the sounds tile on the settings channel), one
  for each kind of moment, each with a short room reverb, following the media volume:

  | Moment | Sound |
  | --- | --- |
  | The selection moves | A recording |
| Moving about the screens a tile opens (settings, profiles, controls, drivers…) and up and down the Guide | A recording, its first beat |
  | Up onto the channel names | The move recording |
  | Nothing further that way | A soft, dull knock |
  | Changing channel | A recording, one going right and one going left |
  | Selecting a green tile (settings, apps, my games…) | A recording |
  | Going back | A recording |
  | A game's sheet, the search keyboard | The select recording |
  | Closing a panel or the keyboard, leaving the experience from the guide | The select recording |
  | Pinning / unpinning | The select / back recordings |
  | Starting a game | A recording |
  | Typing on the on-screen keyboard (a search, a gamertag) | The typing recording |
  | The sounds switch in the guide | A click and two short notes |
  | New games found | The achievement recording |
  | The sign-in notice | The login recording |
  | Startup | A chord that swells and brightens, with a bell at the flash |

## Adapted to the app

| Channel | Tiles |
| --- | --- |
| search | A dark search bar across the whole width, as Bing's was (name or Title ID); the matching games under it once you type. Its keyboard follows the console's: the text on top, a–z with the numbers beside them, Cursor (LB, with an arrow) / Symbols (LT) / Caps (L3) and Cursor (RB) / Accents (RT) / Done down the sides, each with its button drawn as on the console, Backspace and Space at the foot; X backspace, Y space, LB / RB move the cursor, LT symbols, RT accents, L3 caps, Start done, B closes |
| home | Continue (plays the last game you played), my pins, recent, the game you were playing big in the middle, and five more games or the app's own tiles |
| social | Three tiles down the left: who plays (profiles, sign in/switch/create), phone as controller, controls (which holds the controller test and the key mapping); the player's name and line at the top left of the stage, the nine games played last under them, the avatar standing on the floor in front (selected, it floats: A opens the profiles, X the avatar's settings). Time played is in the player's line, and is that player's own (it is kept per profile, from the runs that recorded who was signed in; a run from before that was recorded counts for no one, and what was played last, the recents, stays the library's); the controller test, touch controls and most played game are on the apps and games channels |
| games | As the 2012 games page was laid out: three green tiles down the left (my games & apps, pins, search games); two columns of bigger tiles beside them, a column and a half wide and a row and a half tall (your most played game, then three more of yours); and three lighter tiles down the right (two more games as lines of a list, with their small cover, and recent). A short library leaves install content, updates & DLC and game folders in the big slots, and controller test and phone as controller in the right ones. A collection is chosen under show me in my games & apps |
| apps | Updates & DLC, install content, GPU drivers, controls, touch controls, diagnostics, compare runs, user data, app updates, about, game folders, phone as controller, controller test |
| settings | System (Settings), preferences (Interface), profile, language, data & backup, game folders, GPU drivers, **standard interface** (turns the experience off), about, sounds on/off, app updates, controls, **turn off** (closes the app, as the console's tile switched it off) |

Pins are the library's favorites; "my games & apps" is the whole library with the filters on the
left (all games, pins, recent, each collection). It sits on the same background as home (or the
picture you chose for it), as does every other page of the experience, and shows about five cards
whole with the next one cut off at each edge, the chosen card in the middle. Games start through the library's own launch flow
(`GameActions.play`: who plays, multi-XEX picks, content still on the disc) and its dialogs; X opens
the existing game sheet. Every other tile opens the app's existing screen, and Back returns to the
dashboard. The setup assistant still runs in the standard library (first run, or from About) and
the dashboard comes back when it closes.

## Your own startup and sounds

Settings → Interface has two options for making the experience your own; neither ships any files.

- **Xbox 360 Experience startup**: choose a video (MP4 or WebM, up to 1 GB) and it plays instead
  of the built-in animation each time the dashboard opens, with its own sound, or with your own
  `startup` sound in its place when you have one (the video then plays silent). Any button (the A button too, even over a video) or a
  tap skips it; a video Android cannot play falls back to the built-in animation. **Use built-in**
  goes back to it. **Startup video loudness** plays it, or your startup sound over it, louder than
  the file (+6 dB by default, up to +12 dB), since video players often raise loudness and a plain
  one sounds quiet beside them.
- **Xbox 360 Experience sound pack**: choose a folder of WAV, OGG or MP3 files (up to 2 MB each,
  short is best) named after the moments they replace. Case, spaces, dashes and underscores in the
  names do not matter, and any moment left out keeps its built-in sound. A file that will not load
  plays the built-in sound instead. Your files play at their own volume. **Edit sounds** opens a
  small box of every sound, the sounds down a white left side and the chosen one on a grey right
  side (its name, where it comes from, and lighter-grey rows to hear it, choose a file of its own
  (WAV, OGG or MP3) or put the built-in one back), without a folder.

| File name | Moment |
| --- | --- |
| `move` | Moving between tiles |
| `move_settings` | Moving about the screens a tile opens (settings, profiles, controls, drivers…), and up and down the Guide |
| `header` | Reaching the channel names |
| `edge` | Nothing further that way |
| `channel_next`, `channel_prev` | Changing channel right / left |
| `select` | Selecting a green tile |
| `back` | Going back to home |
| `open`, `close` | Opening / closing a panel or the keyboard |
| `pin`, `unpin` | Pinning / unpinning |
| `launch` | Starting a game |
| `key` | Typing a search |
| `toggle` | The guide's sounds switch |
| `notify` | New games found |
| `login` | The sign-in notice after the startup |
| `startup` | The startup: over the built-in animation, or in place of your video's own sound. It plays on a player of its own, so it can run longer than the animation (it carries on over the dashboard; skipping the startup fades it) |

The files are copied into the app (`files/x360-custom`), so the originals can be moved or deleted.

## The Guide, your tiles, your background, your backup

These follow [DashX360](https://youtube.com/@zivvoz) by ZivvoZ, a fan-made Xbox 360 dashboard for
Windows; they are written anew for Android, with none of DashX360's code or artwork.

- **The Guide**: the device's **Back** key, the one that opens the menu in a game (or the Xbox / Home
  button where the pad sends it, or Select + Start together, or a tap on the player in the top right,
  or on **guide** in the legend along the foot of the dashboard) opens a panel over the dimmed dashboard: the player at its head,
  and three tabs. **games & apps** lists your last five games (A plays), then my games & apps, my
  pins and home; **profile** has who plays, phone as controller, controller test, controls and
  touch controls; **settings** has system, preferences, sounds on/off, standard interface and turn
  off. The top right is the console's: the device's battery (four bars; red when nearly flat, green
  while it charges) beside the ring of light, with the time under them. The neighbouring tabs' names
  run down their strips, on the left as on the right.
  Left / right or LB / RB change tab, up / down move, A chooses, B or Back (or the chord again) closes.
  On the dashboard itself Back opens the Guide, so B is what goes back: from another channel to home,
  where it asks to press again before leaving (a screen opened over the dashboard still takes Back as back).
  Select is bound to nothing in the experience: Android turns a Select no screen takes into a Back press from the pad, and the app
  drops that one (it used to open the Guide on the dashboard, and in Settings it went back to the list of sections). B goes back.
  The chord is Select held, then Start. Select alone does nothing on the dashboard; Start alone opens the Start menu (below). The
  dashboard's legend shows only A select, X details and the guide: B and Start are left off to keep it uncluttered, and still work.
  The dashboard takes both itself, because Android turns a gamepad button nobody handled into a confirm press
  (which launched the game under the cursor when Start was pressed).
- **Button hints**: the Back and Start buttons in a hint bar are flat charcoal pills. Back, the Guide's button, carries a
  return arrow (an arrowhead pointing left on a shaft that turns back on itself); Start a filled white arrow pointing right. Both are drawn in code; the
  menu button's hint reads **Start** in the Xbox 360 Experience.
- **Start menu**: Start, on the dashboard and over any screen the tiles open (Settings, controls...), opens the blade at the left edge (the dashboard's leaves out the line back to the library): it slides in over a
  shade that comes up with it, the first line has the focus once it is in place, and it slides back out (Start, B or Back) before it
  is gone. The window's own dim and fade are left out, so the screen is not darkened before the blade has moved. Its lines make the
  settings' move sound as the focus steps and the select sound when one is chosen, on the dashboard as over the screens, and the
  dashboard's legend steps aside while it is up and returns as the blade slides away.
- **Game art**: X, or a long press, on a game opens its menu: play, details, pin and **game art**.
  Game art has the places to look along the top (LB / RB): **SteamGridDB**, **XboxUnity** (the
  cover library Aurora uses) and **your files**. Under them are the
  game's two pictures: its **Box Art**, shown in my games & apps and on the small tiles, and its
  **Hero**, shown on the game's tiles on the dashboard (my games & apps keeps the box art). A on one lists what the chosen place has for
  it, side by side as it will look (a cover that comes as a whole case is cut down to its front),
  and you pick one; with your files you choose a picture of yours. X clears it.
  XboxUnity is looked up by the game's Title ID and has covers only: for the
  Hero they offer those covers, a band across the middle of the front filling the big tile.
  SteamGridDB finds the game by its name and has real wide heroes as well as box art; it needs an API key of your own, free with a
  SteamGridDB account (Preferences → API), typed in under the pictures (shown as dots unless the
  eye is pressed). It is stored encrypted with a key held in the Android Keystore, in its own
  preferences file that Android's backup and device transfer leave out, as does the experience's
  export; it is only ever sent to steamgriddb.com, over HTTPS. The Guide's **find box art for all games** takes the first cover found for each
  game that has none of yours yet; it says so when every game already has one, or has no Title ID to look it up by, instead of "0 of 0 found".
- **Your own tiles**: X, or a long press, on one of the app's tiles opens a sheet to give it a picture and a name of your own. It still opens the
  same thing; **Reset** gives it back the dashboard's look.
- **Background** (Settings → Interface): a picture of yours behind the tiles, darkened by **Background
  dimming** (45% by default) so the tiles stand out; **Use built-in** goes back to the grey.
- **Avatar** (Settings → Interface): a 3D avatar for the profile signed in, on the social page and in the profile
  picker, in place of the plain figure. **Each profile has its own** (kept under its id, in `x360-custom/avatars/`):
  signing in as another shows that profile's avatar, or the plain figure, never the last one's. A profile gets its
  avatar from **Import avatar** on its own **Edit profile** page (the *3D avatar* line; on **Create profile**, where the profile has
  no id yet, the file is chosen there and goes in when the profile is made), from this row
  (for the profile signed in), or when the sign-in page asks for one. **Replace avatar** swaps it for another file and
  **Remove avatar** (in the same three places) deletes the app's copy and
  puts the plain figure back; the file it was made from is not touched, so it can be imported again. An avatar chosen before profiles had their own goes to the profile that was signed in when it was
  first looked for. Make it at [360sona.com](https://360sona.com) (a fan-made rebuild of the console's avatar editor by Ezra Kruger;
  not affiliated with this project or with Microsoft), export it as a **.glb** with the skeleton (Bones), Textures and
  Animations on, bring the file to the device (it must be under 40 MB) and import it. **How to get an avatar** (on
  the Edit profile page, in this row, and in the sign-in page's sheet) lists those steps and opens the site. It greets once when the page opens,
  then loops its standing-around animation, and every few rounds of that loop (a short stand at first, then a longer one)
  does a gesture from the file, as the console's avatars do: a look round, a stretch, a yawn, a check of its bling, or a
  sigh. Accessories (glasses, hats, hair) are part of the model and move with it. An avatar that carries a **prop** (exported with its own skeleton, and a "Prop: …" animation in which the avatar acts with it) has the prop folded away while it stands; the prop shows during that animation, which is the first gesture it does and then comes round with the others, and the picture is framed to take it in. For the prop to be folded away like that, the avatar has to be exported with Props pressed to Leave out and then to On its own again in 360sona's export options (the how-to says so); otherwise the prop floats beside the avatar while it stands. Every one comes up before any repeats, never the same one
  twice running, and each blends in and out of standing. On the home page the avatar is a visitor (below). They are picked by the names the console gave them, so a
  file without those animations just stands; the cheering ones (Applause, Hooray!, and the rest) are not used. It is drawn once for every refresh of the screen, on the same frame tick as
  the page (120 a second on a 120 Hz screen), so it moves as smoothly as the page round it. The avatar is what the selection lands on: selected, it lifts off
  the floor and hovers with a slow bob, its shadow tightening under it (the plain figure does the same);
  a touch only selects it first, A opens the profiles and X this setting.
  **On the home page** the avatar is not standing there when the page opens: once the dashboard is up it fades in
  (a little over half a second, starting when its first picture is on the screen) near the right edge, beside the
  social tiles peeking in, waves (**Hello there!**, played 1.6 times as fast as the file has it) and, as soon as
  the wave is done, plays **Exit stage right** and runs off the edge of the screen. It does not come back to the home
  page until the dashboard is opened again. The same moment, out of sight on the social page, the avatar plays
  **Enter stage left**: it runs in from that page's left edge and ends standing where it stands there, then carries on
  as above. It always runs in front of the tiles, a selected one (which is lifted above the rest) too. A player who
  goes to the social page while it is still running in finds it on its way, not starting over; one who goes later
  finds it standing. If the player gets to the social page before the visitor has left, the
  avatar runs in as they arrive; if the file has no entrance it fades in where it stands. Signing in as a different
  player starts them at the home page, as the app starting does, and the visit and the entrance happen again for them; the page is
  put back to home behind the studio floor the moment the profile is chosen, so the page the player came from is not seen for a
  moment as the profile page fades. Whether the social figure runs in is read afresh from the session (a page that was
  set up again for the last player does not keep that answer), and is held once the figure is on stage, so the new player's
  entrance is never skipped, however quickly they come to the page. A player who goes on to another channel before the visitor has come on does not get the visit later: the avatar is the one on the social page by then. The visit and the entrance are made once per sign-in: a settings screen or a game opened from the dashboard and closed again brings it back as it was, with nobody waving and the figure already standing, until a different profile is signed in (or the experience is turned off and on). A file without an exit
  keeps its visitor on the home page. Any rigged glTF binary works the same way, so the feature does not
  depend on that site. Only a file the player chose is ever used; nothing is bundled.
- **Profile picture from the gamerpic archive** (Profiles, on a profile's create or edit page: **Browse gamerpics online**,
  next to **Pick avatar**): choose the profile's picture from the Xbox 360 gamerpic archive at
  [xboxgamer.pics](https://xboxgamer.pics) (a fan-run archive, not affiliated with this project or with Microsoft).
  **Most popular** shows the hundred most liked; **By game** lists every game in the archive, with a search, and opens a
  game's own gamerpics. A tap (or A) fetches the picture and uses it as if it had been picked from the device's own
  pictures: the profile cuts its 64 and 32 pixel tiles from it as for any picture, and B goes from a game's pictures back
  to the games. The gamerpics belong to Microsoft and the game publishers, so none is bundled or kept in this repository:
  each is fetched when it is picked, over the archive's own JSON feeds (`/api/popular` and `/api/titles?page=N`, with the
  app's User-Agent), and kept in the app's cache only. Nothing is asked of the site until the browser is opened, and the
  list of games (about 3.5 MB over 95 pages, read one page at a time with a pause between) is kept for a week.
- **Backup** (Settings → Interface): **Export** saves the startup video, sounds, tile pictures and
  names, background, avatar and the experience's settings (not whether it is on) to one .zip; **Import**
  brings a backup back, replacing what is there.

## Every screen

The rest of the app follows the experience through its design system (`XdSkin` in
`ui/design/XdTheme.kt`), so each screen changes without being rewritten:

- **Colours**: the dashboard's dark greys, with the Xbox green for what is chosen or focused and
  white words on it; controller screens no longer take their colour from the game's cover.
- **Words**: Open Sans (standing in for Segoe), titles lighter; page names big, light and
  lowercase at the top left, as the 2012 pages wrote "system settings".
- **Square corners** everywhere (buttons, cards, covers, lists, menus), as Metro drew them.
- **No side bar**: the 2012 dashboard had none. Each screen has a back arrow by its name, which
  goes back to the dashboard where the screen has no other way back.
- **Lists of sections** (Settings, the game sheet…): the chosen line filled with the green. In
  landscape, by touch as with a controller, the lines run down a white left side and what the
  chosen one holds sits on a dark-grey right side.
- **The dashboard's grey backdrop** behind every page, a game's art only a faint wash over it.
- **The in-game menu** (the side bar over a game), after the console's Metro guide: a charcoal band
  across the top with the game's art, its name in light lowercase type, a small light (green while
  the game runs, dim while it is paused) with how it is, the time at the right and the figures in
  a darker strip under it (split by hairlines, a long one such as the driver's name cut short
  and the strip fading at its edge while it scrolls), a green rule under it; the categories as a
  white list down the left (the chosen one filled with a glossy green that fades in and out as the
  choice moves); and the rows of the chosen category on a grey right side, under its name in
  large light type, as lighter-grey boxes with square pills, switches and flat sliders (a bar
  filled green up to a square handle), the one the controller is on in a white frame that eases
  on and off. Each group has its name in light type with a hairline running on from it. Changing
  category brings the name and rows in with a short rise and fade, and a slim bar down the right
  edge shows where a long list is. In portrait, the categories are square tabs over the same
  grey rows.
  Under the categories (after the tabs in portrait) sits a switch, **xbox guide**, and Y does the
  same with a controller: it redraws the same menu as the dashboard's Guide. The game's name, how
  it is and the battery, ring and time (as in the dashboard's Guide) go across the top with the player's picture in the middle, the figures and
  the kept changes in a line under them; the chosen category is a light column of lines (its name
  up the side, the chosen line in green, nine showing at a time and the rest scrolled to) between
  dark strips with the neighbouring categories' names (LB and RB go round); and the buttons run
  along the foot. Every row is there as a line with its glyph and its value at the right: a switch
  as a flat switch, a list as ‹ value › (the arrows are tappable), the chosen row of choices opens
  its choices under its name, a slider is a bar under its name, and the groups' names, notes, the
  HUD preview, More options, "this game" and the exit and log dialogs come with it. It is the same
  menu drawn another way, so the buttons do what they do in the side bar. By touch the foot has
  Continue, Exit game and the way back to the side bar, and a tap beside the blade closes it. The
  choice is kept from one game to the next.
- **Single-page screens** that have a summary (Game folders, About, Test controllers, Phone
  controller, Diagnostics, Compare runs): in landscape a white left side with a green tile of the
  screen's icon and the summary (what it is, the count, the filters, the games to compare), and the
  page's boxes on a grey right side in the lighter grey. In portrait the summary sits on top.
  Test controllers and the key mapping page are the exception: their white left side holds the
  controller drawing alone (no tile), which does not scroll: the drawing takes exactly the room
  the side has, as large as its height and width allow, so all of it always shows. The grey right
  side holds the readings or the keys. The test draws LT and RT at their real travel (0 to 255):
  a pad that sends the L2/R2 key as well as the axis does not jump to 255, and a pad with only the
  key reads as fully pulled.
- **Dialogs** as a light band across the whole screen, dark words on it, the same wherever they
  open from (the dashboard or a settings panel), and the button legend in lowercase.
- **Menus in a sheet** (a profile's options, and the like) are lines of the dashboard's lists: ink on the light band with a hairline
  under each, and the one the focus is on filled with the green, its words and glyph white. A profile's menu and the pages that
  open from it are pages over the whole screen: a charcoal band across the head (under the status bar) with a rule of the green along
  its foot, the player's square picture (gamerpics are square throughout the experience) framed in white and the name in white
  beside it, the content below it (scrolling only if it must) and, where there are buttons, a slim grey bar along the foot with
  them, always in view. The menu's lines share the page's height between them, each with its explanation at the right, so the
  whole menu shows at once on a handheld's screen without scrolling (a longer list scrolls), with, for a controller, the A / B
  legend on the bar along its foot. The pages that open from
  the menu (a profile's saves, the question before a profile goes to the trash, the gamerpic archive, the avatar question at
  sign-in) are the same page, with the title alone where there is no picture to put in the band, and the saves are lines of the
  same list, each game's cover at its left. Choosing a line plays the select sound and backing out of a page (B, the close button, Cancel) the back sound.
  Backing out of any of them goes back to the profile's menu, which stays open under the page. The edit page is a list of lines (the name of each setting at the left, what sets it
  at the right: gamertag, gamerpic, language, region, 3D avatar).
- **The page a game opens on** (while it starts) has the dashboard's backdrop under a dark veil (so the white words hold against
  its light horizon) with two soft lights (a green one rising from a corner, a pale one at the other), the cover in a white frame, the name large and light, and who signs in. The four
  stages of the start are lines of the same lists: the one going on now has the ring of the loading screens turning at its left and
  bold white words (no fill behind it), the finished ones have a green check and the time they took, the rest are dim.
  Under them a green bar fills a step at a time with a sheen going along it, and flat chips say what the game starts with (the
  driver, the frame limit, the resolution; its own settings in green; they are read from the saved settings as the page opens, with the global driver and
  limit, and the game's own replace them once its title is known; their place is kept so nothing moves). Drawn in code, with none of the console's art.
  The page is entered smoothly: launching a game from the dashboard fades the dashboard out (falling back a little) and the page
  in from the dark, in place of the system's slide, the window stays black while the game's process starts, and the page builds
  up a beat at a time (the cover slides in, then the name, the stages one by one, the bar, which then fills, and the chips).

The experience is turned off from the dashboard (settings channel → standard interface) or from
the Xbox Guide (`X360Guide`) with a controller.

## Controls

| | Controller | Touch |
| --- | --- | --- |
| Move | Stick or d-pad; past a channel's edge into the next | — |
| Channels | LB / RB; up to the channel names, then left/right | Swipe, or tap a name |
| Open | A | Tap (a game: tap to select, tap again to play) |
| Game sheet | X | Long press |
| Pin / unpin | Y | — (from the game sheet's favorite) |
| Back | B: to home, then the app's own "press again to leave" | Back |
| Sign in or out | Left / right (LB / RB) to a profile, A to sign it in, B to keep who is signed in | Tap a profile to select it, tap it again to sign it in |

The dashboard hides the system bars while it is on screen, as a console has none.

## Not included

No Microsoft logos, artwork, avatars, boot animation or fonts are bundled. (The one thing fetched is a gamerpic the
player picks while choosing a profile's picture, from the xboxgamer.pics archive, above; it is not part of the app or
this repository.) The sounds are synthesized
in code (`X360Synth`, rendered once into the app's cache), except those that are recordings kept
in `res/raw` as the project owner chose: moving (which the channel names share), moving in settings,
select (which opening, closing and pinning share), back (which unpinning shares), launch, changing
channel left and right, signing in, news and typing on the keyboard (`x360_move`, `x360_move_settings`,
`x360_select`, `x360_back`, `x360_launch`, `x360_page_left`, `x360_page_right`, `x360_login`, `x360_notify`, `x360_key`). A recording is
trimmed of silence and levelled when it is loaded, to the loudness of the sound it stands in for, so
any 16-bit WAV dropped in under that name plays on time at the right volume. A sound pack or **Edit sounds** replaces any of them like any
other. The startup sequence is drawn in code
around the app's own mark, the type is Open Sans (SIL OFL, from the
designer of Segoe; `assets/font-licenses/OpenSans-OFL.txt`), the glyphs are the app's own icons, and
the social channel's figure is a plain mannequin holding the player's place until the player imports a
3D avatar of their own (above).

## Code

`app/src/main/java/xendroid/compose/ui/x360/`: `X360Experience` (the preference), `X360Theme`
(colours, type, the 1280×720 metrics), `X360Grid` (pure controller movement, tested in
`X360GridTest`), `X360Model`, `X360Pages` (the channels' tiles), `X360Tiles`, `X360Dashboard`,
`X360GamesView`, `X360Startup`, `X360Synth` (tested in `X360SynthTest`), `X360Sounds`, the social page's
player (`X360SocialStage`; the hover's numbers are in `X360Hover`, tested in `X360HoverTest`), and the avatar:
`X360AvatarModel` (reads the .glb, plays its animations and skins it on the CPU; no Android classes, tested in
`X360AvatarTest`) and `X360AvatarView` (a transparent `TextureView` with its own EGL/GLES 3 thread that draws it
unlit, since the file has its lighting baked into its textures; a few figures are kept, so the picker's row and the
social page share what they have read). `X360Stand` is where a figure stands and hovers (the social page and the
picker both use it), `X360Cast` the avatar's visit to the home page and where the stage's state is kept (what is
settled on which page, whether the visitor has come and gone, whether the social entrance has been played), `X360ProfilePicker` the sign-in page, `X360Players` what it decides apart from drawing (how many
profiles are in view, where the selection goes, the file name of a profile's avatar; tested in `X360PlayersTest`) and
`X360SignedIn` reads who is signed in for the screens that have no library view model.
`AppNavHost` swaps it in for the library and adds `settings/{section}`.
