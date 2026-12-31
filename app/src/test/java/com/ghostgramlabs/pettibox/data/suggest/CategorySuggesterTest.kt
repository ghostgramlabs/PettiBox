package com.ghostgramlabs.pettibox.data.suggest

import com.ghostgramlabs.pettibox.data.local.CategoryEntity
import com.ghostgramlabs.pettibox.data.metadata.PageFacts
import com.ghostgramlabs.pettibox.domain.model.CategoryPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategorySuggesterTest {

    private val starters = CategoryPalette.Defaults.map { CategoryEntity(it.id, it.name, it.emoji, 0) }
    private fun own(id: String, name: String) = CategoryEntity(id, name, "", 0, userCreated = true)

    private fun suggest(
        url: String? = null, title: String? = null, details: String? = null,
        categories: List<CategoryEntity> = starters, history: List<FiledSave> = emptyList(),
        author: String? = null, facts: PageFacts = PageFacts()
    ) = CategorySuggester.suggest(url, title, details, categories, history, author, facts)

    @Test fun `parts of words don't count`() {
        assertNull(suggest("https://www.facebook.com/p/1", "Facebook post"))
        assertNull(suggest(title = "Rapid growth in capital cities"))
        assertNull(suggest(title = "Taxi strike in Stockholm"))
    }

    @Test fun `one everyday word isn't enough`() {
        assertNull(suggest(title = "How to book a table"))
        assertNull(suggest(title = "A new idea"))
    }

    @Test fun `known sites`() {
        assertEquals("recipes", suggest("https://www.allrecipes.com/x", "Fluffy Pancakes"))
        assertEquals("shopping", suggest("https://www.amazon.co.uk/dp/B0", "Desk lamp"))
        assertEquals("places", suggest("https://maps.app.goo.gl/abc", "Dropped pin"))
        assertEquals("music", suggest("https://open.spotify.com/track/1", "Yellow"))
        assertEquals("watch", suggest("https://www.netflix.com/title/1", "Dark"))
        assertEquals("tech", suggest("https://github.com/a/b", "a/b"))
    }

    @Test fun `lookalike hosts aren't the site`() {
        assertNull(suggest("https://notgithub.com/a", "Hello"))
        assertNull(suggest("https://example.com/?u=github.com", "Hello"))
    }

    @Test fun `what a video is about beats it being a video`() {
        assertEquals("watch", suggest("https://youtu.be/1", "My holiday clip"))
        assertEquals("recipes", suggest("https://youtu.be/1", "Butter chicken recipe"))
        assertEquals("fitness", suggest("https://www.youtube.com/watch?v=1", "20 min full body workout"))
    }

    @Test fun `subject beats news site`() {
        assertEquals("read_later", suggest("https://www.nytimes.com/2026/a", "The long road back"))
        assertEquals("recipes", suggest("https://www.nytimes.com/2026/a", "A pancake recipe for winter"))
    }

    @Test fun `link words count when the title says little`() {
        assertEquals("recipes", suggest("https://example.com/recipes/lemon_cake", "Lemon cake"))
    }

    @Test fun `own collection named in the title wins`() {
        val cats = starters + own("u1", "Work") + own("u2", "Work trips")
        assertEquals("u2", suggest("https://www.booking.com/x", "Hotels for work trips", categories = cats))
        assertNull(suggest(title = "Fireworks tonight", categories = listOf(own("u1", "Work"))))
    }

    @Test fun `own collection in a language without spaces`() {
        assertEquals("u1", suggest(title = "簡単な料理の作り方", categories = starters + own("u1", "料理")))
    }

    @Test fun `learns the site`() {
        val cats = starters + own("u1", "Bikes")
        val history = List(3) { FiledSave("Post $it", "https://www.pinkbike.com/$it", "u1") } +
            List(6) { FiledSave("Thing $it", "https://example.com/$it", "tech") }
        assertEquals("u1", suggest("https://m.pinkbike.com/9", "Something", categories = cats, history = history))
    }

    @Test fun `the user's habit beats the built-in site`() {
        val history = List(4) { FiledSave("Item $it", "https://www.amazon.in/$it", "gifts") } +
            List(6) { FiledSave("Thing $it", "https://example.com/$it", "tech") }
        assertEquals("gifts", suggest("https://www.amazon.in/9", "Desk lamp", history = history))
    }

    @Test fun `learns title words in any language`() {
        val cats = starters + own("u1", "Huerto")
        val history = listOf(
            FiledSave("Cómo plantar tomates", "https://a.es/1", "u1"),
            FiledSave("Tomates en maceta", "https://b.es/1", "u1"),
            FiledSave("Regar tomates en verano", "https://c.es/1", "u1")
        ) + List(6) { FiledSave("Otra cosa $it", "https://d.es/$it", "tech") }
        assertEquals("u1", suggest("https://e.es/1", "Tomates cherry", categories = cats, history = history))
    }

    @Test fun `one earlier save isn't a habit`() {
        val history = listOf(FiledSave("A", "https://site.com/1", "travel"), FiledSave("B", "https://b.com", "tech"))
        assertNull(suggest("https://site.com/2", "C", history = history))
    }

    @Test fun `a catch-all collection isn't the answer to everything`() {
        val history = List(50) { FiledSave("Note $it", "https://s${it % 10}.com/$it", "personal") } +
            FiledSave("X", "https://x1.com", "tech")
        assertNull(suggest("https://new.com/new", "Note to self", history = history))
    }

    @Test fun `mixed site gives no hint`() {
        val history = listOf("travel", "tech", "music", "books", "home", "kids").flatMap { c ->
            List(2) { FiledSave("$c $it", "https://site.com/$c$it", c) }
        }
        assertNull(suggest("https://site.com/new", "Hello", history = history))
    }

    @Test fun `never suggests a collection that's gone`() {
        val left = starters.filterNot { it.id == "recipes" }
        assertEquals("watch", suggest("https://youtu.be/1", "Butter chicken recipe", categories = left))
        assertNull(suggest("https://github.com/a", "a", categories = starters.filterNot { it.id == "tech" }))
    }

    private fun page(html: String, url: String? = null) = PageFacts.from(org.jsoup.Jsoup.parse(html), url)

    @Test fun `a page that says it's a recipe is one, in any language`() {
        val facts = page("""<meta property="og:type" content="article"><script type="application/ld+json">
            {"@context":"https://schema.org","@graph":[{"@type":"WebPage"},{"@type":["Recipe","NewsArticle"],"name":"x"}]}</script>""")
        assertEquals("recipes", suggest("https://blog.example.jp/1", "肉じゃが", facts = facts))
    }

    @Test fun `related items on a page don't count`() {
        val facts = page("""<script type="application/ld+json">
            {"@type":"WebPage","about":{"@type":"Product"},"itemListElement":[{"@type":"Movie"}]}</script>""")
        assertNull(suggest("https://example.com/1", "Hello", facts = facts))
    }

    @Test fun `a specialist shop is about its subject first`() {
        val facts = page("""<meta property="og:type" content="product">""")
        assertEquals("home", suggest("https://www.ikea.com/p/billy", "BILLY", facts = facts))
        assertEquals("shopping", suggest("https://shop.example.com/p/1", "Blue mug", facts = facts))
    }

    @Test fun `broken page data is ignored`() {
        val facts = page("""<script type="application/ld+json">{oops</script><meta property="og:type" content="book">""")
        assertEquals("books", suggest("https://example.com/1", "Dune", facts = facts))
    }

    @Test fun `subject beats a page merely being an article`() {
        val facts = page("""<meta property="og:type" content="article">""")
        assertEquals("read_later", suggest("https://blog.example.com/1", "Thoughts", facts = facts))
        assertEquals("home", suggest("https://blog.example.com/1", "Small living room makeover", facts = facts))
    }

    @Test fun `youtube category and tags`() {
        val facts = page("""<meta itemprop="genre" content="Music">""")
        assertEquals("music", suggest("https://youtu.be/1", "Coldplay - Yellow", facts = facts))
        val lesson = page("""<meta itemprop="genre" content="Education">""")
        assertEquals("learning", suggest("https://youtu.be/1", "Black holes", facts = lesson))
        assertEquals("recipes", suggest("https://youtu.be/1", "Dal recipe", facts = lesson))
    }

    @Test fun `short link uses the real site, a sign-in wall doesn't`() {
        assertEquals("shopping", suggest("https://bit.ly/1", "Lamp", facts = PageFacts(finalUrl = "https://www.amazon.in/dp/1")))
        assertEquals("tech", suggest("https://github.com/a/b", "a", facts = PageFacts(finalUrl = "https://github.com/login?x=1")))
    }

    @Test fun `learns a channel and a subreddit`() {
        val cats = starters + own("u1", "Bikes")
        val other = List(6) { FiledSave("Thing $it", "https://youtu.be/x$it", "music", "By Someone $it") }
        val channel = List(3) { FiledSave("Ride $it", "https://youtu.be/$it", "u1", "By GCN\nYouTube") }
        assertEquals("u1", suggest("https://youtu.be/9", "Episode 9", categories = cats, history = other + channel, author = "GCN"))
        val sub = List(3) { FiledSave("Post $it", "https://www.reddit.com/r/bicycling/comments/$it", "u1") }
        assertEquals("u1", suggest("https://www.reddit.com/r/bicycling/comments/9", "Look", categories = cats, history = other + sub))
    }

    private val recipePage = PageFacts(types = setOf("recipe"))

    @Test fun `an own collection's name says its topic, from the first save`() {
        for (name in listOf("Cooking", "My Recipes", "Things to cook", "Cocina", "Mes recettes", "रेसिपी", "料理", "Рецепты", "Tarifler", "Masakan", "وصفات")) {
            assertEquals(name, "u1", suggest("https://blog.example.com/1", "Lasagne", facts = recipePage, categories = starters + own("u1", name)))
        }
        for (name in listOf("Movies to see", "Peliculas", "Películas", "観たい映画", "Фильмы", "Watchlist")) {
            assertEquals(name, "u1", suggest("https://www.imdb.com/title/1", "Dune", categories = starters + own("u1", name)))
        }
        assertEquals("u1", suggest("https://github.com/a/b", "a/b", categories = starters + own("u1", "Coding")))
    }

    @Test fun `German starter names are known`() {
        assertEquals(setOf("beauty"), TopicNames.of("Schönheit")?.topics)
        assertEquals(setOf("shopping"), TopicNames.of("Einkaufen")?.topics)
    }

    @Test fun `a name without a topic isn't given one`() {
        for (name in listOf("Stuff", "Mom", "日本", "Project X", "Misc")) assertNull(name, TopicNames.of(name))
    }

    @Test fun `a narrower collection only takes what fits it`() {
        val cats = starters + own("u1", "Vegan recipes")
        assertEquals("u1", suggest("https://a.com/1", "Vegan lasagne", facts = recipePage, categories = cats))
        assertEquals("recipes", suggest("https://a.com/1", "Beef stew", facts = recipePage, categories = cats))
        assertEquals("u1", suggest("https://a.com/1", "Beef stew", facts = recipePage, categories = cats.filterNot { it.id == "recipes" }))
        assertEquals("u2", suggest("https://www.booking.com/1", "Hotels in Japan", categories = starters + own("u2", "Japan trip")))
    }

    @Test fun `where the user files a topic beats the starter`() {
        val cats = starters + own("u1", "Grandma")
        val history = listOf(
            FiledSave("Apple pie", "https://www.allrecipes.com/1", "u1"),
            FiledSave("Easy bread recipe", "https://b.com/1", "u1"),
            FiledSave("Kotlin", "https://github.com/x/y", "tech")
        )
        assertEquals("u1", suggest("https://c.com/1", "Lasagne", facts = recipePage, categories = cats, history = history))
        assertEquals("tech", suggest("https://github.com/a/b", "a/b", categories = cats, history = history))
    }

    @Test fun `same unknown site filed in an own collection`() {
        val history = List(3) { FiledSave("Dish $it", "https://blog.example.com/$it", "u1") }
        assertEquals("u1", suggest("https://blog.example.com/9", "Lasagne", facts = recipePage, categories = starters + own("u1", "Grandma"), history = history))
    }

    @Test fun `a recipe on a news site isn't a news habit`() {
        val history = List(4) { FiledSave("Story $it", "https://www.nytimes.com/$it", "read_later") }
        assertEquals("recipes", suggest("https://www.nytimes.com/9", "Lasagne", facts = recipePage, history = history))
    }

    @Test fun `a new habit takes over`() {
        val cats = starters + own("u1", "Grandma")
        val old = List(20) { FiledSave("Dish $it", "https://www.allrecipes.com/$it", "recipes") }
        val new = List(3) { FiledSave("New dish $it", "https://www.allrecipes.com/n$it", "u1") }
        assertEquals("recipes", suggest("https://www.allrecipes.com/9", "Lasagne", categories = cats, history = old))
        assertEquals("u1", suggest("https://www.allrecipes.com/9", "Lasagne", categories = cats, history = new + old))
    }

    @Test fun `a renamed starter goes by its new name`() {
        val renamed = starters.map { if (it.id == "recipes") it.copy(name = "Bikes") else it }
        assertNull(suggest("https://a.com/1", "Lasagne", facts = recipePage, categories = renamed))
        assertEquals("recipes", suggest("https://a.com/1", "Ten great bikes", categories = renamed))
    }

    @Test fun `an everyday collection name isn't a match by itself`() {
        assertNull(suggest(title = "How do batteries work", categories = starters + own("u1", "Work")))
    }

    @Test fun `a large history is quick`() {
        val history = List(1000) { FiledSave("Some longer title about thing number $it", "https://s${it % 40}.com/a/b/$it", "u${it % 9}", "By Me\nSite\nA description of the page") }
        val cats = starters + List(9) { own("u$it", "Own $it") }
        repeat(3) { suggest("https://s1.com/x", "Easy lasagne recipe", facts = recipePage, categories = cats, history = history) }
        val start = System.nanoTime()
        suggest("https://s1.com/x", "Easy lasagne recipe", facts = recipePage, categories = cats, history = history)
        val ms = (System.nanoTime() - start) / 1_000_000
        println("suggest took $ms ms")
        org.junit.Assert.assertTrue("took $ms ms", ms < 500)
    }

    @Test fun `odd links don't crash`() {
        assertNull(suggest("https://", "Hi"))
        assertNull(suggest("not a link", "Hi"))
        assertNull(suggest("https://example.com/100%/a b|c", "Hi"))
    }
}
