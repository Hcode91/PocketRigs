package app.gamenative.service.battlenet

import java.util.Locale

/**
 * The Windows games Blizzard's servers deliver, from DroidDeck's list (GPL-3.0).
 *
 * [Title.uid] is the game's install id, [Title.code] the one its sign-in ticket is made for and
 * [Title.product] its name on the version servers.
 */
object BattleNetTitles {
    data class Title(
        val uid: String,
        val name: String,
        val code: String,
        val product: String,
        /** The name Blizzard's account page lists the game under, when it is not [name]. */
        val accountName: String = name,
        val steam: Int? = null,
        /** Key art path: `@` is Blizzard's asset host, `#` its catalog host. */
        val art: String = "",
        /** Free to play: listed for every account, since Blizzard lists it only once it has been played. */
        val free: Boolean = false,
    ) {
        val heroUrl: String
            get() = when {
                art.startsWith("@") -> ASSETS + art.drop(1)
                art.startsWith("#") -> CATALOG + art.drop(1)
                steam != null -> "$STEAM/$steam/library_hero.jpg"
                else -> ""
            }

        val coverUrl: String get() = steam?.let { "$STEAM/$it/library_600x900.jpg" } ?: heroUrl
    }

    private const val ASSETS = "https://blz-contentstack-images.akamaized.net/v3/assets/bltf408a0557f4e4998/"
    private const val CATALOG = "https://catalog.blzstatic.com/"
    private const val STEAM = "https://cdn.cloudflare.steamstatic.com/steam/apps"

    val all = listOf(
        Title("wow", "World of Warcraft", "WoW", "wow", art = "@blt80af93933ab07df3/68b8bf2d804a9776216cd63e/Midnight_keyart.png"),
        Title("wow_classic", "World of Warcraft Classic", "WoWC", "wow_classic", art = "@blt6a80c8e7260f84f2/690d2219b415dd246153245b/BCC.png"),
        Title("wow_classic_era", "World of Warcraft Classic Era", "WoWC", "wow_classic_era", accountName = "World of Warcraft Classic", art = "@blt6a80c8e7260f84f2/690d2219b415dd246153245b/BCC.png"),
        Title("wow_classic_anniversary", "World of Warcraft Classic Anniversary", "WoWC", "wow_anniversary", accountName = "World of Warcraft Classic", art = "@blt6a80c8e7260f84f2/690d2219b415dd246153245b/BCC.png"),
        Title("wow_forever", "World of Warcraft: Forever", "WoWF", "wowf", art = "@blt1d58537e928b17c5/6ae2c99668c747dd1b4f558b/WoW_Forever_AnimatedTrailerSupportAssets_BnetShop_1920x1080.png"),
        Title("diablo3", "Diablo III", "D3", "d3", art = "#f96/8d92f4d8bd316d3787f02d8a86935d6a-Store_Product_960x540_D3.jpg"),
        Title("s2", "StarCraft II", "S2", "s2", art = "@blt4b6d6857f147a6de/61254804841f180993fedb61/6885-32192.png", free = true),
        Title("s1", "StarCraft", "S1", "s1", art = "@blt03d69a4563a6ae63/6a34b50f799ece2cb2da248c/9458-28298.jpg", free = true),
        Title("hs_beta", "Hearthstone", "WTCG", "hsb", art = "@blt5a3d84e1d0b2bbcf/662aea9f842cecfd4fd95327/HS_Key_Art_SG2.png", free = true),
        Title("heroes", "Heroes of the Storm", "Hero", "hero", art = "@blt73de967d17ca81ca/67db7dea931b380b4c76239a/Hanamura_Loading_Screen7.png", free = true),
        Title("prometheus", "Overwatch 2", "Pro", "pro", steam = 2357570, free = true),
        Title("w3", "Warcraft III: Reforged", "W3", "w3", art = "@blt66c211421d2c5495/6a7e66d8dee8846a67cba6fa/WC_Rebirth_Announce_BnetShop_ComparsionCard_Reforged_1920x1080.png"),
        Title("viper", "Call of Duty: Black Ops 4", "VIPR", "viper", art = "@bltd11d425fcbbe3c46/63eecbbd1e040260dfbede83/BO4_(2).png"),
        Title("odin", "Call of Duty: Modern Warfare", "ODIN", "odin", steam = 2000950, art = "#ffe/5e9926e8de75095fa953b8e71aea966c-_Kronos-Bnet_Game-Card_Feature_3A_Standard-960x540.jpg"),
        Title("lazarus", "Call of Duty: Modern Warfare 2 Campaign Remastered", "LAZR", "lazr", art = "#7f/ec4770b465f107f24f9a46a66d163ab9-Lazarus-Bnet_Placeholder-Card_PDG-960x540-For_20200331.jpg"),
        Title("zeus", "Call of Duty: Black Ops Cold War", "ZEUS", "zeus", art = "@blt3e4e126b8153648b/63eeca6b998e686b2e53b748/CW-keyArt-thumb.jpg"),
        Title("fore", "Call of Duty: Vanguard", "FORE", "fore", art = "@bltff4d6ec7afd2e49a/63f695ff583a5b674fbcde69/CODVG_Reveal_Ultimate_Keyart_Textless-Bnet-Launcher_Content_UI_(Phoenix)-1920x1080_01a_FINAL.jpg"),
        Title("auks", "Call of Duty: Modern Warfare II", "AUKS", "auks", art = "@bltd31831eda9199937/62abc0df5cbe472513c0ce59/Cortez_Base_Game-Bnet_Game-Card_Feature-960x540.jpg"),
        Title("pinta", "Call of Duty: Modern Warfare III", "PNTA", "pinta", steam = 2519060, art = "@bltd6fa384b60ff3fbd/64cc2fe367e57a3aa2cec653/Jupiter_Coming_Soon-Bnet_Game-Content_UI_(Phoenix)-EN-1920x1080_textless.jpg"),
        Title("wlby", "Crash Bandicoot 4: It's About Time", "WLBY", "wlby", steam = 1378990, art = "@blt861e34883e31a113/63eec7f166192b60e0205205/CB4_Launch_Keyart_CTA_02-Bnet-Launcher_Launcher_2.0-1920x1080_textless.jpg"),
        Title("osi", "Diablo II: Resurrected", "OSI", "osi"),
        Title("rtro", "Blizzard Arcade Collection", "RTRO", "rtro", art = "@bltc2737ca8175c8330/620d7693f2a06e30446fa9c7/BCO_PR_Shop_Assets_prod-thumb_TS01.jpg"),
        Title("anbs", "Diablo Immortal", "ANBS", "anbs", art = "@bltcd126fd51eb09be1/6a21ee1fc451656b3d6841b5/DI_Art_Warlock-Login_illustration_(all_classes)-Illustration_(2).png", free = true),
        Title("fenris", "Diablo IV", "Fen", "fenris", steam = 2344520, art = "@blt8de255bf153ad1e2/63d0275cd791066264c678f4/en_D4_pre-purchase_blog_1920x1080_Primary_TS01.jpg"),
        Title("d1", "Diablo", "D1", "drtl", art = "@bltf183b52d38f5d94e/65a089802357a8ed25a05da1/blizzard_diablo_launch_desktop_shopproductasset_bchbnet_stat_enus_1920x1080_EE01.png"),
        Title("w1", "Warcraft: Orcs & Humans", "W1", "war1", art = "@blt20214ec16801085a/65a07418cd72b186912c1fac/blizzard_warcraft1_launch_desktop_shopproductasset_bchbnet_stat_enus_1920x1080_EE01.png"),
        Title("w2", "Warcraft II: Battle.net Edition", "W2", "w2bn", art = "@blt45a874eacd7a27e4/65a08bf2db6bb9361a1fbc63/blizzard_warcraft2_launch_desktop_shopproductasset_bchbnet_stat_enus_1920x1080_EE01.png"),
        Title("w1r", "Warcraft: Remastered", "W1R", "w1r", art = "#7d/405b3c58ecc70c495dcf4b333cdd9e01-WC01_keyArt_finalcopy.png"),
        Title("w2r", "Warcraft II: Remastered", "W2R", "w2r", art = "#7d/924e7c287781c84865b662d20029680c-WC02_KeyArt_finalcopyV2.png"),
        Title("gryphon", "Warcraft Rumble", "GRY", "gryphon", art = "@bltd22bde30bb1b973e/652d87d52c84c8e75f881b5f/SplashAnims_landscape_1.png"),
        Title("aris", "Doom: The Dark Ages", "ARIS", "aris", steam = 3017860, art = "@bltc5face49eea05c7e/67ca48cb4b61d73198918ba6/shop_product_feature_card_aries_standard.webp"),
        Title("scorpio", "Sea of Thieves", "SCOR", "scor", steam = 1172620, art = "@blt82dbffc2b51e8aa1/67a562cc7113284f3b17ff7d/phx_notification_browsing_card_scorpio_announce.webp"),
        Title("arkansas", "The Outer Worlds 2", "ARK", "ark", steam = 1449110, art = "@blt4a061067c30285dc/6837812aedfd13b46a16c38b/shop_asset_gallery_card_arkansas_wishlist.webp"),
        Title("libra", "Tony Hawk's Pro Skater 3 + 4", "LBRA", "lbra", steam = 2545710),
        Title("aqua", "Avowed", "AQUA", "aqua", steam = 2457220, art = "@blte982469df0746ee4/672ea9f71dee4754a60cde05/shop_product_edition_card_avowed_standard.jpg"),
    )

    fun byUid(uid: String): Title? = all.firstOrNull { it.uid == uid }

    /** Names the account page uses that differ from the game's own. */
    private val aliases = mapOf("pro" to listOf("overwatch"))

    private fun wanted(title: Title) = listOf(title.accountName.lowercase(Locale.ROOT)) + aliases[title.product].orEmpty()

    private fun clean(name: String) = name.lowercase(Locale.ROOT).replace("\u00ae", "").replace("\u2122", "").trim()

    /**
     * The games behind the account page's names, plus the free ones. A name that is exactly a game's
     * own belongs to it alone: "World of Warcraft: Forever" is not also retail World of Warcraft.
     */
    fun owned(names: List<String>): List<Title> {
        val matched = names.map(::clean).flatMapTo(HashSet()) { have ->
            all.filter { have in wanted(it) }.ifEmpty {
                all.filter { title -> wanted(title).any { have.startsWith("$it:") || have.startsWith("$it (") } }
            }
        }
        return all.filter { it.free || it in matched }
    }
}
