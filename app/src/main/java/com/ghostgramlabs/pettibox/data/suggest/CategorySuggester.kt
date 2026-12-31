package com.ghostgramlabs.pettibox.data.suggest

import androidx.room.ColumnInfo
import com.ghostgramlabs.pettibox.data.local.CategoryEntity
import com.ghostgramlabs.pettibox.data.local.SaveItemEntity
import com.ghostgramlabs.pettibox.data.metadata.PageFacts
import com.ghostgramlabs.pettibox.domain.model.CategoryPalette
import com.ghostgramlabs.pettibox.domain.model.ContentType
import java.net.URLDecoder

/** A save the user has already filed: what [CategorySuggester] learns from. */
data class FiledSave(
    val title: String,
    val url: String?,
    @ColumnInfo(name = "category_id") val categoryId: String,
    /** Start of what the link's page said about itself; "By <author>" comes first. */
    val details: String? = null
)

/**
 * Guesses which collection a new save belongs in. Runs on the phone, from
 * four kinds of evidence added up per collection:
 *
 *  - how the user filed earlier saves from the same site or with the same
 *    words in the title. Works for their own collections and in any language;
 *  - one of their own collections being named in the content;
 *  - what the page declares itself to be (see [PageFacts]), in any language;
 *  - built-in sites and English words for a set of topics.
 *
 * Topics share their ids with the starter collections, but aren't tied to
 * them: a topic goes to whichever collection the user keeps it in (see [Shelf]).
 *
 * Words are compared whole, so "facebook" isn't "book" and "taxi" isn't "tax".
 */
object CategorySuggester {

    /** Below this it's a coin toss, and no hint beats a wrong one. */
    private const val THRESHOLD = 1.5

    /** For a save that's already on the shelf, from what was kept about it. */
    fun suggest(item: SaveItemEntity, categories: List<CategoryEntity>, history: List<FiledSave>): String? = suggest(
        url = item.url,
        title = item.title,
        details = listOfNotNull(item.notes, item.ocrText).joinToString("\n").take(1000),
        categories = categories,
        history = history,
        author = item.ocrText?.takeIf { item.contentType == ContentType.LINK.name }?.let(::authorIn)
    )

    fun suggest(
        url: String?,
        title: String?,
        /** Page description, or shared text beyond the title. Weaker evidence. */
        details: String?,
        categories: List<CategoryEntity>,
        history: List<FiledSave>,
        author: String? = null,
        facts: PageFacts = PageFacts()
    ): String? {
        if (categories.isEmpty()) return null
        // The page behind a short link, unless it only led to a sign-in wall.
        val link = Link.of(facts.finalUrl)?.takeUnless { it.isGate } ?: Link.of(url)
        val page = Page(link, title.orEmpty(), details.orEmpty(), facts.topics)

        val scores = HashMap<String, Double>()
        fun add(id: String, points: Double) {
            if (points > 0) scores.merge(id, points, Double::plus)
        }

        learn(link, author, page.titleWords.toSet(), history, ::add)

        // Named in the content. Longest name first: "Work trips" beats "Work".
        val raw = listOfNotNull(title, details).joinToString(" ")
        categories.filter(::isOwn)
            .map { it to namedIn(it, page, raw) }
            .filter { it.second > 0 }
            .maxWithOrNull(compareBy({ it.second }, { it.first.name.length }))
            ?.let { (c, points) -> add(c.id, points) }

        val topics = HashMap(declared(facts.types))
        TOPICS.keys.forEach { topic -> topics.merge(topic, topicScore(topic, page), Double::plus) }
        // Two topics that live in one collection don't make it twice as likely.
        val shelf = Shelf(categories, history, page)
        val shelved = HashMap<String, Double>()
        for ((topic, points) in topics) {
            if (points < 1.0) continue
            val (id, sure) = shelf.collectionFor(topic) ?: continue
            shelved.merge(id, points * sure, ::maxOf)
        }
        shelved.forEach { (id, points) -> add(id, points) }

        // Deleted and locked collections aren't in the list, so the next best wins.
        val known = categories.mapTo(HashSet()) { it.id }
        return scores.entries
            .filter { it.key in known && it.value >= THRESHOLD }
            .maxWithOrNull(compareBy({ it.value }, { it.key }))
            ?.key
    }

    /** Made by the user, or a starter they renamed: its name says what it's for, not its id. */
    private fun isOwn(c: CategoryEntity) =
        c.userCreated || CategoryPalette.Defaults.none { it.id == c.id && it.name == c.name }

    private fun namedIn(c: CategoryEntity, page: Page, raw: String): Double {
        val name = words(c.name).joinToString(" ")
        val everyday = name in EVERYDAY_NAMES
        return when {
            c.emoji.isNotBlank() && c.emoji in raw -> 6.0
            // Japanese, Thai and the like put no spaces between words.
            name.length >= 2 && name.all(::isUnspaced) && name in raw -> 6.0
            name.length < 3 -> 0.0
            " $name " in page.title -> if (everyday) 1.0 else 6.0
            " $name " in page.path || " $name " in page.topics -> if (everyday) 0.75 else 3.0
            " $name " in page.details -> if (' ' in name) 3.0 else if (everyday) 0.0 else 1.0
            else -> 0.0
        }
    }

    /** Which collection a topic belongs in, for this user. */
    private class Shelf(
        private val categories: List<CategoryEntity>,
        private val history: List<FiledSave>,
        private val page: Page
    ) {
        private val known = categories.mapTo(HashSet()) { it.id }
        private val filed by lazy {
            history.take(400).map { Page(Link.of(it.url), it.title, it.details.orEmpty(), emptyList()) to it.categoryId }
        }
        private val sameSite by lazy {
            if (page.link == null || page.link.site in BROAD_SITES) emptyList()
            else filed.filter { it.first.link?.site == page.link.site }
        }
        private val named = categories.filter(::isOwn).mapNotNull { c -> TopicNames.of(c.name)?.let { c.id to it } }

        /** The collection's id and how sure it is, 0 to 1. */
        fun collectionFor(topic: String): Pair<String, Double>? {
            // Where the user has been putting it lately beats any name. Saves
            // from this site with no topic of their own were likely the same.
            habit(sameSite.filter { (p, _) -> topicScore(topic, p) >= 2 || TOPICS.keys.none { topicScore(it, p) >= 2 } })
                ?.let { return it to 1.0 }
            habit(filed.filter { (p, _) -> topicScore(topic, p) >= 2 })?.let { return it to 1.0 }

            val own = named.filter { topic in it.second.topics }
            // "Vegan recipes" for a vegan recipe...
            own.firstOrNull { (_, m) -> m.extra.isNotEmpty() && m.extra.all(page::mentions) }?.let { return it.first to 1.0 }
            // ...then "My recipes" for any, before the starter they made it instead of...
            own.firstOrNull { (_, m) -> m.extra.isEmpty() && m.topics.size == 1 }?.let { return it.first to 1.0 }
            categories.firstOrNull { it.id == topic && !isOwn(it) }?.let { return it.id to 1.0 }
            // ...and a narrower one only when nothing fits better.
            return own.firstOrNull()?.let { it.first to 0.8 }
        }

        /** The latest five decide, so a new habit takes over from an old one. */
        private fun habit(group: List<Pair<Page, String>>): String? {
            val latest = group.take(5)
            return latest.groupingBy { it.second }.eachCount().maxByOrNull { it.value }
                ?.takeIf { it.value >= 2 && it.value * 2 > latest.size && it.key in known }?.key
        }
    }

    /** A save's words, each field ready for whole-word lookups: " like this ". */
    private class Page(val link: Link?, titleText: String, detailText: String, topicList: List<String>) {
        // A bare link used as its own title says nothing the link doesn't.
        val titleWords = words(titleText.replace(URL, " "))
        val title = padded(titleWords)
        val path = padded(link?.pathWords.orEmpty())
        val details = padded(words(detailText.replace(URL, " ")))
        // Kept apart, so a phrase can't form across two topics.
        val topics = padded(topicList.flatMap { words(it) + "|" })
        private val folded by lazy { TopicNames.fold(title + path + topics + details) }

        fun mentions(foldedWord: String) =
            if (foldedWord.all(::isUnspaced)) foldedWord in folded else " $foldedWord " in folded

        private fun padded(words: List<String>) = words.joinToString(" ", " ", " ")
    }

    private fun topicScore(topic: String, page: Page): Double {
        // The address nearly every online shop gives its items.
        val shop = if (topic == "shopping" && " products " in page.path) 1.5 else 0.0
        return shop + TOPICS.getValue(topic).sumOf { rule ->
            val site = if (page.link != null && rule.sites.any(page.link::isOn)) rule.siteWeight else 0.0
            site + wordScore(rule, page)
        }
    }

    /** Points for where saves like this one went before. */
    private fun learn(link: Link?, author: String?, title: Set<String>, history: List<FiledSave>, add: (String, Double) -> Unit) {
        if (history.isEmpty()) return
        val prior = history.groupingBy { it.categoryId }.eachCount()

        // Where [group] usually went. The +1 keeps two or three saves from
        // counting as certainty.
        fun vote(group: List<FiledSave>, weight: Double, overUsual: Boolean = false): Map<String, Double> {
            val points = HashMap<String, Double>()
            group.groupingBy { it.categoryId }.eachCount().forEach { (id, count) ->
                val share = count / (group.size + 1.0)
                if (count < 2 || share < 0.5) return@forEach
                val usual = if (overUsual) prior.getValue(id).toDouble() / history.size else 0.0
                val lift = if (usual >= 1.0) 0.0 else (share - usual) / (1 - usual)
                points[id] = weight * lift * (count / 3.0).coerceAtMost(1.0)
            }
            return points
        }

        // The same channel, writer or subreddit is the closest match there is.
        val by = author?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        // Only the latest, so changing where things go is picked up quickly.
        val sameSource = history.filter { saved ->
            (by != null && saved.author == by) ||
                (link?.section != null && Link.of(saved.url)?.let { it.site == link.site && it.section == link.section } == true)
        }.take(5)
        vote(sameSource, 6.0).forEach { (id, points) -> add(id, points) }

        if (link != null) {
            // Everything ends up on YouTube or Instagram, so those say less.
            vote(history.filter { Link.of(it.url)?.site == link.site }.take(5), if (link.site in BROAD_SITES) 2.5 else 5.0)
                .forEach { (id, points) -> add(id, points) }
        }

        val siteWords = link?.site?.split('.')?.toSet().orEmpty()
        val useful = title.filter { it.length >= 3 && it !in siteWords && it !in STOP_WORDS && !it.all(Char::isDigit) }
        if (useful.isEmpty()) return
        val titles = history.map { it to words(it.title).toSet() }
        val byWords = HashMap<String, Double>()
        for (word in useful) {
            // Counted against how full a collection is: any word is common in a
            // catch-all one, and that shouldn't make it the answer to everything.
            vote(titles.filter { word in it.second }.map { it.first }, 3.0, overUsual = true)
                .forEach { (id, points) -> if (points > 0) byWords.merge(id, points, Double::plus) }
        }
        byWords.forEach { (id, points) -> add(id, points.coerceAtMost(4.0)) }
    }

    private fun wordScore(rule: Rule, page: Page): Double {
        fun score(phrases: List<String>, inTitle: Double, inPath: Double, inTopics: Double, inDetails: Double) = phrases.sumOf {
            when (it) {
                in page.title -> inTitle
                in page.path -> inPath
                in page.topics -> inTopics
                in page.details -> inDetails
                else -> 0.0
            }
        }
        return (score(rule.strong, 3.0, 2.0, 1.5, 1.0) + score(rule.weak, 1.0, 0.75, 0.75, 0.5)).coerceAtMost(4.0)
    }

    /** Points per topic for what the page says it is; the clearest type counts, not the sum. */
    private fun declared(types: Set<String>): Map<String, Double> {
        val best = HashMap<String, Double>()
        for (type in types) {
            val (id, points) = TYPES[type] ?: continue
            best[id] = maxOf(best[id] ?: 0.0, points)
        }
        return best
    }

    private val FiledSave.author: String?
        get() = details?.let(::authorIn)

    private fun authorIn(details: String): String? =
        details.lineSequence().firstOrNull()?.takeIf { it.startsWith("By ") }?.drop(3)?.trim()?.lowercase()

    private fun words(text: String): List<String> =
        WORD.findAll(text.lowercase()).map { it.value.removeSuffix("'s").removeSuffix("’s") }.toList()

    private fun isUnspaced(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI -> true
        else -> c == 'ー'
    }

    private class Link(val site: String, private val path: String) {
        val pathWords = words(path.replace('_', ' '))

        /** The subreddit, channel or account on a big site. */
        val section: String? = path.split('/').filter { it.isNotEmpty() }.let { parts ->
            when {
                parts.size >= 2 && site.endsWith("reddit.com") && parts[0] == "r" -> parts[1]
                site in BROAD_SITES -> parts.firstOrNull()?.takeIf { it.startsWith("@") }
                site == "github.com" -> parts.firstOrNull()
                else -> null
            }
        }

        /** A sign-in or consent page that stood in for the real one. */
        val isGate: Boolean = site.startsWith("consent.") || site.startsWith("accounts.") || site.startsWith("login.") ||
            pathWords.firstOrNull() in setOf("login", "signin", "consent", "supported", "sorry", "captcha", "challenge")

        /**
         * "allrecipes.com" is that site and its subdomains, "google.com/maps"
         * a part of one, and a bare "amazon" the brand in any country.
         */
        fun isOn(pattern: String): Boolean {
            val domain = pattern.substringBefore('/')
            val onSite = if ('.' in domain) site == domain || site.endsWith(".$domain")
            else domain in site.split('.').dropLast(1)
            return onSite && ('/' !in pattern || path.startsWith("/" + pattern.substringAfter('/')))
        }

        companion object {
            fun of(url: String?): Link? {
                if (url.isNullOrBlank()) return null
                // By hand: java.net.URI rejects the unescaped characters real links have.
                val rest = url.substringAfter("://", "").ifEmpty { return null }
                val end = rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it }
                val host = rest.substring(0, end).substringAfterLast('@').substringBefore(':').lowercase()
                    .removePrefix("www.").removePrefix("m.").removePrefix("mobile.")
                if (host.isEmpty()) return null
                val path = rest.substring(end).substringBefore('?').substringBefore('#')
                val decoded = runCatching { URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
                return Link(SHORT_HOSTS[host] ?: host, decoded.lowercase())
            }
        }
    }

    private class Rule(
        val id: String,
        val sites: List<String> = emptyList(),
        val siteWeight: Double = 3.0,
        /** Enough on their own in a title. */
        strong: List<String> = emptyList(),
        /** Everyday words: they only count together, or with other evidence. */
        weak: List<String> = emptyList()
    ) {
        val strong = strong.map { " $it " }
        val weak = weak.map { " $it " }
    }

    private fun list(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** schema.org / Open Graph type to topic. */
    private val TYPES: Map<String, Pair<String, Double>> = buildMap {
        fun put(id: String, points: Double, types: String) = list(types).forEach { put(it, id to points) }
        put("recipes", 6.0, "recipe")
        put("watch", 5.0, "movie, tvseries, tvseason, tvepisode, video.movie, video.tv_show, video.episode")
        put("books", 5.0, "book, books.book, audiobook")
        put("music", 5.0, "musicrecording, musicalbum, musicplaylist, musicgroup, musiccomposition, music.song, music.album, music.playlist, music.radio_station")
        put("food_spots", 5.0, "restaurant, cafeorcoffeeshop, foodestablishment, barorpub, bakery, fastfoodrestaurant, restaurant.restaurant")
        put("learning", 5.0, "course, learningresource, quiz")
        put("work", 5.0, "jobposting")
        put("fitness", 5.0, "exerciseplan, exerciseaction")
        put("travel", 4.0, "hotel, lodgingbusiness, resort, hostel, vacationrental, touristtrip, touristdestination, flight")
        put("places", 4.0, "touristattraction, museum, park, beach, landmarksorhistoricalbuildings, placeofworship")
        put("health", 4.0, "medicalwebpage, medicalcondition, drug, medicalentity")
        put("home", 4.0, "realestatelisting, apartment, house, singlefamilyresidence")
        // Less than a known site: furniture from IKEA is for the home first.
        put("shopping", 2.5, "product, productgroup, og:product, product.item, product.group")
        put("tech", 3.0, "softwareapplication, mobileapplication, webapplication, softwaresourcecode, techarticle, apireference")
        // YouTube's categories. Only Music is dependable; the title can outvote the rest.
        put("music", 4.0, "genre:music")
        put("learning", 2.0, "genre:education")
        put("tech", 2.0, "genre:science & technology")
        put("travel", 2.0, "genre:travel & events")
        put("watch", 2.0, "genre:film & animation, genre:movies, genre:shows, genre:trailers")
        // Nearly every blog post says this, so anything about the subject wins.
        put("read_later", 1.5, "article, newsarticle, blogposting, reportagenewsarticle, opinionnewsarticle, analysisnewsarticle")
    }

    private val URL = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+(?:['’]s\\b)?")

    private val SHORT_HOSTS = mapOf(
        "youtu.be" to "youtube.com", "redd.it" to "reddit.com", "pin.it" to "pinterest.com",
        "twitter.com" to "x.com", "amzn.to" to "amazon.com", "amzn.in" to "amazon.in",
        "vm.tiktok.com" to "tiktok.com", "fb.watch" to "facebook.com"
    )

    private val BROAD_SITES = setOf(
        "youtube.com", "instagram.com", "facebook.com", "x.com", "reddit.com", "tiktok.com",
        "pinterest.com", "google.com", "threads.net", "linkedin.com", "medium.com", "wikipedia.org",
        "en.wikipedia.org", "t.me", "whatsapp.com"
    )

    private val STOP_WORDS = list(
        "the, and, for, with, from, your, you, are, was, this, that, how, what, why, when, who, can, all, " +
            "new, best, top, com, www, http, https, video, watch, official, saved, quick, save, image, untitled"
    ).toSet()

    private val RULES = listOf(
        Rule(
            "recipes",
            list("allrecipes.com, foodnetwork.com, food52.com, epicurious.com, seriouseats.com, smittenkitchen.com, cooking.nytimes.com, nytimes.com/recipes, bonappetit.com, tasty.co, bbcgoodfood.com, hebbarskitchen.com, cookpad.com, delish.com, food.com, simplyrecipes.com, thekitchn.com, cookieandkate.com, sanjeevkapoor.com, vegrecipesofindia.com, marmiton.org, chefkoch.de, giallozafferano.it, kingarthurbaking.com, nefisyemektarifleri.com, tudogostoso.com.br, reddit.com/r/recipes, reddit.com/r/cooking, reddit.com/r/baking, reddit.com/r/mealprep, reddit.com/r/eatcheap"),
            strong = list("recipe, recipes, ingredients, meal prep, cook time, how to cook, how to bake"),
            weak = list("bake, baked, baking, cooking, cook, homemade, tasty, kitchen, dinner, easy, sauce, vegan, pancakes, chicken, cake, cookies, soup, curry, pasta, salad, bread, chocolate")
        ),
        Rule(
            "food_spots",
            list("yelp, zomato, opentable, resy.com, doordash.com, ubereats.com, swiggy.com, michelin.com, thefork.com, grubhub.com, eater.com, theinfatuation.com, tabelog.com, reddit.com/r/foodnyc"),
            strong = list("restaurant, restaurants, cafe, cafes, coffee shop, brunch, where to eat, street food"),
            weak = list("menu, dinner, lunch, bar, food, eat")
        ),
        Rule(
            "places",
            list("maps.app.goo.gl, goo.gl/maps, google.com/maps, maps.google.com, maps.apple.com, openstreetmap.org, atlasobscura.com, alltrails.com, waze.com"),
            strong = list("viewpoint, hidden gems, places to visit"),
            weak = list("museum, park, beach, trail")
        ),
        Rule(
            "travel",
            list("airbnb, booking.com, kayak, expedia, tripadvisor, hotels.com, skyscanner, lonelyplanet.com, makemytrip.com, cleartrip.com, agoda.com, hostelworld.com, trip.com, vrbo.com, goibibo.com, irctc.co.in, rome2rio.com, wikivoyage.org, trivago, thepointsguy.com, reddit.com/r/travel, reddit.com/r/solotravel, reddit.com/r/backpacking"),
            strong = list("itinerary, travel guide, things to do in, backpacking, road trip, travel"),
            weak = list("flight, flights, hotel, hotels, visa, trip, vacation, airport, tour")
        ),
        Rule(
            "music",
            list("open.spotify.com, spotify.com, soundcloud.com, music.apple.com, music.youtube.com, bandcamp.com, music.amazon.com, gaana.com, jiosaavn.com, genius.com, deezer.com, tidal.com, last.fm, pitchfork.com, ultimate-guitar.com, shazam.com, beatport.com, wynk.in, reddit.com/r/music, reddit.com/r/listentothis"),
            strong = list("playlist, lyrics, official audio, music video, official music video, remix, soundtrack"),
            weak = list("song, songs, album, music, concert, acoustic, cover, feat, ft")
        ),
        Rule(
            "watch",
            list("netflix.com, primevideo.com, hotstar.com, hulu.com, disneyplus.com, imdb.com, letterboxd.com, rottentomatoes.com, max.com, vimeo.com, twitch.tv, crunchyroll.com, justwatch.com, trakt.tv, themoviedb.org, tv.apple.com, jiocinema.com, sonyliv.com, zee5.com, mubi.com, dailymotion.com, ted.com, reddit.com/r/movies, reddit.com/r/television, reddit.com/r/netflixbestof, reddit.com/r/videos"),
            strong = list("official trailer, trailer, watch later, documentary, full movie, short film"),
            weak = list("movie, movies, film, series, season, episode, teaser")
        ),
        // A video is only something to watch when nothing says what it's about.
        Rule("watch", list("youtube.com"), siteWeight = 1.5),
        Rule(
            "books",
            list("goodreads.com, audible, bookshop.org, barnesandnoble.com, storytel.com, thestorygraph.com, gutenberg.org, archive.org/details, librarything.com, openlibrary.org, wattpad.com, scribd.com/book, penguinrandomhouse.com, reddit.com/r/books, reddit.com/r/suggestmeabook"),
            strong = list("novel, novels, reading list, audiobook, books to read, book review, paperback, hardcover, kindle edition"),
            weak = list("book, books, author, fiction, kindle, bestseller")
        ),
        Rule(
            "tech",
            list("github.com, gitlab.com, stackoverflow.com, developer.android.com, dev.to, npmjs.com, kotlinlang.org, jetbrains.com, news.ycombinator.com, techcrunch.com, theverge.com, arstechnica.com, huggingface.co, 9to5mac.com, 9to5google.com, androidpolice.com, androidauthority.com, xda-developers.com, tomshardware.com, engadget.com, gsmarena.com, stackexchange.com, developer.mozilla.org, pypi.org, docker.com, producthunt.com, play.google.com/store/apps, apps.apple.com, freecodecamp.org, geeksforgeeks.org, digitalocean.com, reddit.com/r/programming, reddit.com/r/android, reddit.com/r/technology, reddit.com/r/webdev, reddit.com/r/kotlin, reddit.com/r/python, reddit.com/r/linux"),
            strong = list("programming, kotlin, javascript, typescript, python, sdk, open source, github, debugging, android studio, software"),
            weak = list("api, code, coding, app, android, linux, developer, ai, laptop, gadget")
        ),
        Rule(
            "learning",
            list("coursera.org, udemy.com, edx.org, skillshare.com, khanacademy.org, duolingo.com, masterclass.com, brilliant.org, ocw.mit.edu, codecademy.com, w3schools.com, quizlet.com, byjus.com, futurelearn.com, datacamp.com, unacademy.com, reddit.com/r/learn, reddit.com/r/getstudying"),
            strong = list("tutorial, tutorials, online course, certification, crash course, for beginners, lecture"),
            weak = list("course, lesson, lessons, learn, study, explained, exam, guide")
        ),
        Rule(
            "fitness",
            list("strava.com, onepeloton.com, fitbod.me, myfitnesspal.com, muscleandstrength.com, garmin.com, darebee.com, bodybuilding.com, runnersworld.com, cult.fit, menshealth.com, reddit.com/r/fitness, reddit.com/r/bodyweightfitness, reddit.com/r/running"),
            strong = list("workout, workouts, fitness, home gym, hiit, strength training, marathon training"),
            weak = list("exercise, exercises, gym, running, muscle, abs, yoga, training")
        ),
        Rule(
            "health",
            list("headspace.com, calm.com, webmd.com, mayoclinic.org, healthline.com, nhs.uk, medlineplus.gov, verywellhealth.com, verywellmind.com, clevelandclinic.org, 1mg.com, practo.com, who.int, reddit.com/r/meditation"),
            strong = list("meditation, wellness, mental health, symptoms, nutrition, mindfulness"),
            weak = list("health, healthy, sleep, yoga, doctor, diet, anxiety, vitamin")
        ),
        Rule(
            "beauty",
            list("sephora, nykaa.com, ulta.com, maccosmetics.com, byrdie.com, allure.com, fentybeauty.com, purplle.com, reddit.com/r/skincareaddiction, reddit.com/r/makeupaddiction"),
            strong = list("skincare, skin care, makeup, sunscreen, moisturizer, hairstyle, hairstyles, nail art, lipstick"),
            weak = list("beauty, hair, nails, serum, skin, glow")
        ),
        Rule(
            "style",
            list("vogue, gq.com, hm.com, zara.com, uniqlo.com, nike.com, adidas, asos.com, myntra.com, ajio.com, shein.com, zalando, farfetch.com, net-a-porter.com, puma.com, levi.com, hypebeast.com, whowhatwear.com, reddit.com/r/malefashionadvice, reddit.com/r/streetwear"),
            strong = list("outfit, outfits, fashion, streetwear, lookbook, capsule wardrobe"),
            weak = list("style, shoes, sneakers, dress, jacket, wear")
        ),
        Rule(
            "home",
            list("ikea.com, houzz.com, wayfair.com, apartmenttherapy.com, zillow.com, thespruce.com, redfin.com, rightmove.co.uk, architecturaldigest.com, homedepot.com, lowes.com, pepperfry.com, magicbricks.com, 99acres.com, reddit.com/r/homeimprovement, reddit.com/r/interiordesign, reddit.com/r/gardening, reddit.com/r/diy"),
            strong = list("home decor, interior design, living room, home improvement, gardening, houseplants, diy furniture"),
            weak = list("decor, furniture, bedroom, garden, renovation, cleaning, diy, kitchen")
        ),
        Rule(
            "finance",
            list("bloomberg.com, investing.com, marketwatch.com, finance.yahoo.com, wsj.com, moneycontrol.com, zerodha.com, groww.in, investopedia.com, coinbase.com, coinmarketcap.com, tradingview.com, nerdwallet.com, economictimes.indiatimes.com, livemint.com, cnbc.com, ft.com, screener.in, morningstar.com, reddit.com/r/personalfinance, reddit.com/r/investing, reddit.com/r/stocks"),
            strong = list("mutual fund, mutual funds, investing, personal finance, stock market, income tax, credit card, crypto"),
            weak = list("stock, stocks, budget, invoice, tax, taxes, investment, money, savings, bank")
        ),
        Rule(
            "design",
            list("behance.net, dribbble.com, figma.com, awwwards.com, fonts.google.com, canva.com, mobbin.com, unsplash.com, coolors.co, dafont.com, smashingmagazine.com, nngroup.com, freepik.com, reddit.com/r/design, reddit.com/r/graphic_design"),
            strong = list("typography, graphic design, ui design, ux design, logo design, color palette, web design"),
            weak = list("design, font, fonts, logo, illustration, ux, ui")
        ),
        Rule(
            "gifts",
            sites = list("uncommongoods.com, giftcards.com, fnp.com, igp.com, notonthehighstreet.com"),
            strong = list("gift, gifts, gift ideas, gift guide, present ideas"),
            weak = list("birthday, anniversary, christmas")
        ),
        Rule(
            "kids",
            sites = list("pbskids.org, babycenter.com, whattoexpect.com, firstcry.com, lego.com, parents.com, reddit.com/r/parenting"),
            strong = list("for kids, toddler, toddlers, parenting, newborn, preschool, bedtime story, coloring pages"),
            weak = list("kids, baby, children, toys, school")
        ),
        Rule(
            "work",
            list("atlassian.net, slack.com, notion.so, trello.com, asana.com, linkedin.com/jobs, indeed.com, glassdoor.com, naukri.com, monday.com, wellfound.com, hbr.org, greenhouse.io, lever.co"),
            strong = list("resume, careers, cover letter, job interview, job opening, meeting notes"),
            weak = list("job, jobs, career, meeting, office, hiring, productivity")
        ),
        Rule(
            "docs",
            list("docs.google.com, drive.google.com, dropbox.com, scribd.com, onedrive.live.com, sheets.google.com, slides.google.com, 1drv.ms, overleaf.com, docusign.com"),
            strong = list("user manual, passport, insurance policy, warranty"),
            weak = list("pdf, manual, document, receipt, invoice, form")
        ),
        Rule(
            "ideas",
            strong = list("moodboard, mood board, brainstorm"),
            weak = list("idea, ideas, inspiration, inspo, creative")
        ),
        Rule(
            "ideas", list("pinterest"), siteWeight = 1.5
        ),
        Rule(
            "shopping",
            list("amazon, flipkart.com, etsy.com, ebay, walmart.com, target.com, bestbuy.com, aliexpress.com, temu.com, meesho.com, rakuten, mercadolibre, shopee, lazada, newegg.com, costco.com, croma.com, reliancedigital.in, nykaafashion.com, wish.com, reddit.com/r/deals, reddit.com/r/buildapcsales"),
            strong = list("price drop, coupon, wishlist, buy online, on sale, black friday, discount code"),
            weak = list("buy, price, deal, deals, discount, cart, shop, sale, review")
        ),
        Rule(
            "read_later",
            list("medium.com, substack.com, longreads.com, nytimes.com, theguardian.com, wired.com, theatlantic.com, newyorker.com, technologyreview.com, bbc.com, washingtonpost.com, economist.com, aeon.co, theverge.com/features, vox.com, npr.org, reuters.com, apnews.com, cnn.com, time.com, thehindu.com, indianexpress.com, timesofindia.indiatimes.com, ndtv.com, lemonde.fr, elpais.com, spiegel.de, forbes.com, businessinsider.com, quantamagazine.org, nautil.us, wikipedia.org"),
            // Any subject word in the headline should win over "it's an article".
            siteWeight = 2.0,
            strong = list("newsletter, essay, blog post, long read"),
            weak = list("article, opinion, interview, analysis, blog")
        )
    )

    private val TOPICS: Map<String, List<Rule>> = RULES.groupBy { it.id }

    /** Collection names too common as words for a mention to mean much. */
    private val EVERYDAY_NAMES = list(
        "work, home, house, watch, style, personal, idea, ideas, read, reading, new, fun, life, me, stuff, " +
            "things, other, misc, random, later, good, best, love, help, links, saved, family, tools, video, videos, news"
    ).toSet()
}
