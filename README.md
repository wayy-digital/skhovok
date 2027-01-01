<img src="docs/icon.png" width="96" alt="Skhovok icon">

# Skhovok

A crypto wallet for Android that keeps the keys on your phone. An account is optional, no ads.

[Русская версия](README.ru.md) · [Website](https://skhovok-app.vercel.app)

<p>
<img src="docs/home.webp" width="32%" alt="Home: balance and history">
<img src="docs/assets.webp" width="32%" alt="Assets: total, shares and coins">
<img src="docs/market.webp" width="32%" alt="Market: prices of coins">
<img src="docs/swap.webp" width="32%" alt="Swap">
<img src="docs/savings.webp" width="32%" alt="Savings: deposit, safe and goals">
<img src="docs/settings.webp" width="32%" alt="Settings">
</p>

The sums and transfers in the pictures are made up.

## What it does

- **Networks:** Bitcoin, Ethereum, Solana, TRON, BNB Smart Chain, Base, Arbitrum, Optimism, Polygon, Avalanche, Litecoin, Dogecoin, TON.
- **Transfers:** send and receive, request a sum by QR code or link, receipts as a picture or PDF.
- **Swaps:** inside the app, between networks too. There is a way to get a coin for network fees when you have none.
- **Savings:** deposits through Lido and Aave, a safe that holds a sum until a date, goals.
- **Market:** prices, charts, price alerts, NFTs. You can publish your own picture and sell it.
- **Your card:** one QR code for all networks. It can be added to Google Wallet as a card with your name and addresses; it is not for payments.
- **Profile:** sign in with Google or use the wallet on this phone only. The server keeps a name and a photo, and never the wallet or its addresses. Photos are looked at before others see them.
- **Websites:** connects to apps in the browser by QR code, on Ethereum-compatible networks.
- **Buying by card:** opens Mercuryo, an outside service with its own fees and checks.
- **Widgets, 25 languages, light and dark themes.**

## Install

Download the APK from the [website](https://skhovok-app.vercel.app). Android 8.0 or newer. Later versions install from inside the app, and each one is checked for its hash and signature first.

**F-Droid:** open Settings, Repositories, tap + and paste this address. It is this project's own repository, not the F-Droid catalogue.

```
https://raw.githubusercontent.com/wayy-digital/skhovok/fdroid/repo?fingerprint=9C7995D1D678A83A6E5BEA3B2DF76974670F071500EE7275B57BF5970AF75861
```

The APK from the website and from this address includes two closed Google libraries: `play-services-pay` adds the card to Google Wallet, and `firebase-messaging` wakes the phone when there is news from the developer (only a signal passes through Google, never words, names or addresses). The `fdroid` flavour is built without them.

## Fees

The wallet is free. It takes 0.5% of a swap and 3% of the price of a picture sold in the app. Both are shown before you confirm. Networks and exchanges charge their own fees on top.

## Security

- Keys are created on the phone and never leave it. They are encrypted with a key derived from your PIN and another one from Android Keystore.
- Anyone who has your recovery phrase has your money. Write it down on paper. Nobody can restore it for you.
- Answers from servers are not taken on trust: a swap is signed only for the sum, the contract and the recipient shown on the screen.
- **There has been no independent security audit.** Start with small sums.

## Build

You need JDK 17 or newer and the Android SDK.

```
./gradlew :app:assembleSiteDebug            # APK
./gradlew :app:testSiteDebugUnitTest        # tests
```

For a build you publish yourself, take your own free project ID at [dashboard.walletconnect.com](https://dashboard.walletconnect.com) and put it into `gradle.properties`.

There are three builds. `site` updates itself, `play` and `fdroid` leave updates to their stores. In `fdroid` the daily count of phones and error reports stay off until you switch them on. The code of the website is not here.

```
core/   cryptography without Android: keys, addresses, transactions
data/   storage, networks, prices, swaps, deposits
ui/     screens, theme, components
```

## Licence

The code is under the [GPL-3.0](LICENSE). Icon and name of Skhovok stay with the project: give your own build its own.

## Used here

[Heroicons](https://heroicons.com) (MIT) and [Roboto Flex](https://fonts.google.com/specimen/Roboto+Flex) (OFL). Their licences are in `licenses/`. Names and logos of coins belong to their owners.
