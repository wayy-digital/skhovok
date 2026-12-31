package ua.skhovok.wallet.data

/** Built-in tokens. Every contract was checked on chain (symbol, decimals, price) when this list was generated. */
object Catalog {
    private const val IMG = "https://coin-images.coingecko.com/coins/images/"
    private fun t(net: Net, address: String, symbol: String, name: String, decimals: Int, cgId: String, logo: String) =
        Asset(net, address, symbol, name, decimals, if (logo.isEmpty()) null else IMG + logo, cgId)

    val tokens: List<Asset> = listOf(
        t(Net.ETHEREUM, "0xdAC17F958D2ee523a2206206994597C13D831ec7", "USDT", "Tether USD", 6, "tether", "325/large/Tether.png"),
        t(Net.ETHEREUM, "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48", "USDC", "USD Coin", 6, "usd-coin", "6319/large/USDC.png"),
        t(Net.ETHEREUM, "0x6B175474E89094C44Da98b954EedeAC495271d0F", "DAI", "Dai Stablecoin", 18, "dai", "9956/large/Badge_Dai.png"),
        t(Net.ETHEREUM, "0x2260FAC5E5542a773Aa44fBCfeDf7C193bc2C599", "WBTC", "Wrapped BTC", 8, "wrapped-bitcoin", "7598/large/WBTCLOGO.png"),
        t(Net.ETHEREUM, "0xae7ab96520DE3A18E5e111B5EaAb095312D7fE84", "stETH", "Liquid staked Ether 2.0", 18, "staked-ether", "13442/large/steth_logo.png"),
        t(Net.ETHEREUM, "0x514910771AF9Ca656af840dff83E8264EcF986CA", "LINK", "ChainLink Token", 18, "chainlink", "877/large/Chainlink_Logo_500.png"),
        t(Net.ETHEREUM, "0x1f9840a85d5aF5bf1D1762F925BDADdC4201F984", "UNI", "Uniswap", 18, "uniswap", "12504/large/uniswap-logo.png"),
        t(Net.ETHEREUM, "0x7Fc66500c84A76Ad7e9c93437bFc5Ac33E2DDaE9", "AAVE", "Aave Token", 18, "aave", "12645/large/aave-token-round.png"),
        t(Net.ETHEREUM, "0x95aD61b0a150d79219dCF64E1E6Cc01f0B64C4cE", "SHIB", "SHIBA INU", 18, "shiba-inu", "11939/large/shiba.png"),
        t(Net.ETHEREUM, "0x6982508145454Ce325dDbE47a25d4ec3d2311933", "PEPE", "Pepe", 18, "pepe", "29850/large/pepe-token.jpeg"),
        t(Net.ETHEREUM, "0x0D8775F648430679A709E98d2b0Cb6250d2887EF", "BAT", "Basic Attention Token", 18, "basic-attention-token", "677/large/basic-attention-token.png"),
        t(Net.ETHEREUM, "0xD533a949740bb3306d119CC777fa900bA034cd52", "CRV", "Curve DAO Token", 18, "curve-dao-token", "12124/large/Curve.png"),
        t(Net.ETHEREUM, "0x0F5D2fB29fb7d3CFeE444a200298f468908cC942", "MANA", "Decentraland", 18, "decentraland", "878/large/decentraland-mana.png"),
        t(Net.ETHEREUM, "0x3845badAde8e6dFF049820680d1F14bD3903a5d0", "SAND", "The Sandbox", 18, "the-sandbox", "12129/large/sandbox_logo.jpg"),
        t(Net.ETHEREUM, "0x7Ddc52c4De30e94Be3A6A0A2b259b2850f421989", "GMT", "GoMining Token", 18, "gmt-token", "15662/large/GoMining_Logo.webp"),
        t(Net.BNB, "0x55d398326f99059fF775485246999027B3197955", "USDT", "Tether USD", 18, "tether", "325/large/Tether.png"),
        t(Net.BNB, "0x8AC76a51cc950d9822D68b83fE1Ad97B32Cd580d", "USDC", "USD Coin", 18, "usd-coin", "6319/large/USDC.png"),
        t(Net.BNB, "0x7130d2A12B9BCbFAe4f2634d864A1Ee1Ce3Ead9c", "BTCB", "BTCB Token", 18, "binance-bitcoin", "14108/large/Binance-bitcoin.png"),
        t(Net.BNB, "0x2170Ed0880ac9A755fd29B2688956BD959F933F8", "ETH", "Ethereum Token", 18, "ethereum", "279/large/ethereum.png"),
        t(Net.BNB, "0x0E09FaBB73Bd3Ade0a17ECC321fD13a19e81cE82", "CAKE", "PancakeSwap Token", 18, "pancakeswap-token", "12632/large/pancakeswap-cake-logo_%281%29.png"),
        t(Net.POLYGON, "0xc2132D05D31c914a87C6611C10748AEb04B58e8F", "USDT", "Tether USD", 6, "tether", "325/large/Tether.png"),
        t(Net.POLYGON, "0x3c499c542cEF5E3811e1192ce70d8cC03d5c3359", "USDC", "USD Coin", 6, "usd-coin", "6319/large/USDC.png"),
        t(Net.POLYGON, "0x7ceB23fD6bC0adD59E62ac25578270cFf1b9f619", "WETH", "Wrapped Ether", 18, "weth", "2518/large/weth.png"),
        t(Net.ARBITRUM, "0xFd086bC7CD5C481DCC9C85ebE478A1C0b69FCbb9", "USDT", "Tether USD", 6, "tether", "325/large/Tether.png"),
        t(Net.ARBITRUM, "0xaf88d065e77c8cC2239327C5EDb3A432268e5831", "USDC", "USD Coin", 6, "usd-coin", "6319/large/USDC.png"),
        t(Net.ARBITRUM, "0x912CE59144191C1204E64559FE8253a0e49E6548", "ARB", "Arbitrum", 18, "arbitrum", "16547/large/arb.jpg"),
        t(Net.BASE, "0xfde4C96c8593536E31F229EA8f37b2ADa2699bb2", "USDT", "Tether USD", 6, "tether", "325/large/Tether.png"),
        t(Net.BASE, "0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913", "USDC", "USD Coin", 6, "usd-coin", "6319/large/USDC.png"),
        t(Net.BASE, "0xcbB7C0000aB88B473b1f5aFd9ef808440eed33Bf", "cbBTC", "Coinbase Wrapped BTC", 8, "coinbase-wrapped-btc", "40143/large/cbbtc.webp"),
        t(Net.OPTIMISM, "0x94b008aA00579c1307B0EF2c499aD98a8ce58e58", "USDT", "Tether USD", 6, "tether", "325/large/Tether.png"),
        t(Net.OPTIMISM, "0x0b2C639c533813f4Aa9D7837CAf62653d097Ff85", "USDC", "USD Coin", 6, "usd-coin", "6319/large/USDC.png"),
        t(Net.OPTIMISM, "0x4200000000000000000000000000000000000042", "OP", "Optimism", 18, "optimism", "25244/large/Token.png"),
        t(Net.AVALANCHE, "0x9702230A8Ea53601f5cD2dc00fDBc13d4dF4A8c7", "USDT", "Tether USD", 6, "tether", "325/large/Tether.png"),
        t(Net.AVALANCHE, "0xB97EF9Ef8734C71904D8002F8b6Bc66Dd9c48a6E", "USDC", "USD Coin", 6, "usd-coin", "6319/large/USDC.png"),
        t(Net.SOLANA, "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", "USDC", "USD Coin", 6, "usd-coin", "6319/large/USDC.png"),
        t(Net.SOLANA, "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB", "USDT", "Tether USD", 6, "tether", "325/large/Tether.png"),
        t(Net.SOLANA, "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN", "JUP", "Jupiter", 6, "jupiter-exchange-solana", "34188/large/jup.png"),
        t(Net.SOLANA, "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263", "BONK", "Bonk", 5, "bonk", "28600/large/bonk.jpg"),
        t(Net.SOLANA, "6p6xgHyF7AeE6TZkSmFsko444wqoP15icUSqi2jfGiPN", "TRUMP", "Official Trump", 6, "official-trump", "53746/large/trump.png"),
        t(Net.SOLANA, "2zMMhcVQEXDtdE6vsFS7S7D5oUodfJHE8vd1gnBouauv", "PENGU", "Pudgy Penguins", 6, "pudgy-penguins", "52622/large/PUDGY_PENGUINS_PENGU_PFP.png"),
        t(Net.SOLANA, "rndrizKT3MK1iimdxRdWabcF7Zg7AR5T4nud4EkHBof", "RENDER", "Render", 8, "render-token", "11636/large/rndr.png"),
        t(Net.TON, "EQCxE6mUtQJKFnGfaROTKOt1lZbDiiX1kCixRv7Nw2Id_sDs", "USDT", "Tether USD", 6, "tether", "325/large/Tether.png"),
        t(Net.TRON, "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t", "USDT", "Tether USD", 6, "tether", "325/large/Tether.png"),
    )
    val byId = tokens.associateBy { it.id }

    /** Aave V3 pool contract per network. */
    val aavePools = mapOf(
        Net.ETHEREUM to "0x87870Bca3F3fD6335C3F4ce8392D69350B4fA4E2",
        Net.BNB to "0x6807dc923806fE8Fd134338EABCA509979a7e0cB",
        Net.POLYGON to "0x794a61358D6845594F94dc1DB02A252b5b4814aD",
        Net.ARBITRUM to "0x794a61358D6845594F94dc1DB02A252b5b4814aD",
        Net.OPTIMISM to "0x794a61358D6845594F94dc1DB02A252b5b4814aD",
        Net.AVALANCHE to "0x794a61358D6845594F94dc1DB02A252b5b4814aD",
        Net.BASE to "0xA238Dd80C259a72e81d7e4664a9801593F98d1c5",
    )
    const val LIDO = "0xae7ab96520DE3A18E5e111B5EaAb095312D7fE84"
    /** The only contract the exchange screen may send funds or approvals to. */
    const val LIFI_ROUTER = "0x1231DEB6f5749EF6cE6943a275A1D3E7486F4EaE"
}
