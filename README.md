# Need Owt?

<img src="docs/icon.png" width="96" align="right" alt="" />

Shared shopping lists that live on your own server. An Android app, a web version for everything else, and one small Docker container.

- Share a list with a QR code, a link or a short code. No accounts or passwords
- Changes show on everyone's phone within a second, with who added what
- Works with no signal. Changes are kept and sent when it's back
- Sorts itself by aisle, and remembers when you move something
- Offers the things you usually buy, the ones you're due first
- Type "2 pints of milk, eggs, bread" to add them all at once
- Share a recipe or a message to it from another app, and tick what you need
- Scan the barcode on an empty packet, or say what you need
- Save the things for a meal, and add them all with a tap
- "I'm at the shop" tells everyone, and puts the aisles in that shop's order
- Notes for each list, for brands, sizes and what not to get
- Can't get something? It comes back next time you shop
- Home screen widget you can tick things off from
- An alert when someone adds something

The app is Kotlin and the server is Node. The only outside code is [ZXing](https://github.com/zxing/zxing), which reads barcodes, and [qrcode-generator](https://github.com/kazuhikoarase/qrcode-generator), which draws the invite squares. Android 12 or newer.

## 1. Run the server on Unraid

**Compose:** Docker tab → Compose → **Add New Stack**, paste in [`compose.yml`](compose.yml), then **Compose Up**.

**Or a template:** copy [`unraid/need-owt.xml`](unraid/need-owt.xml) to `/boot/config/plugins/dockerMan/templates-user/`, then choose **need-owt** in Docker → Add Container.

If Unraid can't download the image, make it public first: your GitHub profile → Packages → need-owt → Package settings → Change visibility.

Open the container's log to find the **setup code**. Use it to join as the first person, in the app or at `http://YOUR-UNRAID-IP:42070`.

## 2. Make it work away from home

The app needs to reach the server from the shop. With Cloudflare Tunnel, add a public hostname such as `shop.yourdomain.com` pointing to `http://YOUR-UNRAID-IP:42070`. Use that address in the app from the start, because invite links are made from it.

Without this it still works: changes made while you're out are sent when you're back on your wifi.

## 3. Get the app

**[NeedOwt.apk](https://github.com/wellsey001/need-owt/releases/latest/download/NeedOwt.apk)**, or find it in Knock-Off. Without Knock-Off, the app checks for new versions itself and can install them.

On an iPhone, open an invite link in Safari, then Share → Add to Home Screen.

## Good to know

- **Alerts** are checked about every 15 minutes. **Instant alerts** in Settings makes them arrive in seconds, by staying connected. The web version has alerts too, over https. On an iPhone, add it to the Home Screen first, then turn them on in Settings.
- **What leaves your server:** scanned barcodes are looked up on [Open Food Facts](https://world.openfoodfacts.org), and recipe links are opened to find the ingredients. Web alerts go through the browser maker's own service, encrypted so it can't read them. Nothing else goes out.
- **Barcodes** it doesn't know, or that you rename, are remembered for everyone on your server.
- **Codes:** invites last a week and work for anyone who has them. Removing someone from a list cancels its old invites. The setup code always works, so keep it to yourself.
- **Another device:** Settings → Use it on another device gives a code that signs in as you.
- **Backups:** a copy of the database is kept in `appdata/need-owt/backups` each day for a week. To go back to one, stop the container, delete `needowt.db-wal` and `needowt.db-shm`, and copy it over `needowt.db`.

## Working on it

| Folder | What's in it |
|---|---|
| `server/` | The server and the web version. `npm test` runs its tests |
| `android/` | The app |
| `shared/` | The aisles and what goes in them, used by both, and examples both are tested against |

To teach it a new item, add it to `shared/aisles.json`.

`shared/words.json` holds the words it needs for reading recipes and speech.

Fonts: Knewave, Londrina Solid and Atkinson Hyperlegible ([licences](docs/font-licences.txt)).
