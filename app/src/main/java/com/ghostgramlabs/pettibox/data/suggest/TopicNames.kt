package com.ghostgramlabs.pettibox.data.suggest

import java.text.Normalizer

/**
 * Reads a topic out of a collection's name, so one called "Cooking", "Películas"
 * or "Vegan recipes" gets what [CategorySuggester] knows about the matching
 * starter from the first save. Names come in any of the app's languages, not
 * just the one it's set to: people mix them, and libraries sync across phones.
 */
internal object TopicNames {

    /** [extra]: words that narrow the name, like "vegan"; none = the topic as a whole. */
    data class Match(val topics: Set<String>, val extra: List<String>)

    fun of(name: String): Match? {
        val words = WORD.findAll(fold(name)).map { it.value }.toList()
        if (words.isEmpty()) return null
        val topics = LinkedHashSet<String>()
        val extra = ArrayList<String>()
        var i = 0
        while (i < words.size) {
            // The longest name starting here: "home decor" before "home".
            val length = (minOf(MAX_WORDS, words.size - i) downTo 1)
                .firstOrNull { words.subList(i, i + it).joinToString(" ") in BY_NAME }
            if (length != null) {
                topics += BY_NAME.getValue(words.subList(i, i + length).joinToString(" "))
                i += length
                continue
            }
            val word = words[i++]
            // Japanese is written without spaces: look inside the word.
            val inside = if (word.any(::isJapanese)) JAPANESE.firstOrNull { it in word } else null
            if (inside != null) {
                topics += BY_NAME.getValue(inside)
                JAPANESE_FILLER.fold(word.replace(inside, " ")) { rest, filler -> rest.replace(filler, " ") }
                    .split(' ').filter { it.isNotEmpty() }.let(extra::addAll)
            } else if (word !in FILLER) {
                extra += word
            }
        }
        return if (topics.isEmpty()) null else Match(topics, extra)
    }

    /** Lowercase, without accents: "Peliculas" is "Películas". Indic vowel signs stay. */
    fun fold(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(ACCENTS, "")

    private fun isJapanese(c: Char) = c in '\u3040'..'\u30ff' || c in '\u4e00'..'\u9fff'

    private val ACCENTS = Regex("[\\u0300-\\u036f\\u200c\\u200d]")
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+")

    private fun names(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private val NAMES: Map<String, List<String>> = mapOf(
        "recipes" to names(
            "وصفات, রেসিপি, rezepte, συνταγές, recetas, recettes, रेसिपी, resep, レシピ, പാചകക്കുറിപ്പുകൾ, " +
            "receitas, рецепты, சமையல் குறிப்புகள், వంటకాలు, tarifler, công thức nấu ăn, recipes, recipe, " +
            "cooking, cook, cookbook, baking, bakes, food, foods, meals, meal ideas, dinner ideas, desserts, " +
            "cocina, cuisine, kochen, backen, cozinha, culinaria, cucina, ricette, кулинария, খাবার, रसोई, " +
            "खाना, masakan, 料理, ご飯, yemek, yemekler, nấu ăn, طبخ"
        ),
        "travel" to names(
            "سفر, ভ্রমণ, reisen, ταξίδια, viajes, voyages, यात्रा, jalan-jalan, 旅行, യാത്ര, viagens, " +
            "путешествия, பயணம், ప్రయాణం, seyahat, du lịch, travel, trips, trip, vacation, vacations, " +
            "holiday, holidays, travels, traveling, travelling, wanderlust, itinerary, itineraries, urlaub, " +
            "reise, vacaciones, viaje, vacances, voyage, viagem, ferias, viaggi, отпуск, поездки, liburan, " +
            "tatil, घूमना, 旅"
        ),
        "fitness" to names(
            "لياقة, ফিটনেস, fitness, γυμναστική, ejercicio, sport, फ़िटनेस, kebugaran, フィットネス, ഫിറ്റ്നസ്, " +
            "exercícios, спорт, உடற்பயிற்சி, ఫిట్‌నెస్, spor, thể dục, gym, workout, workouts, exercise, " +
            "exercises, training, yoga, running, entrenamiento, treino, academia, musculation, ジム, 筋トレ, " +
            "olahraga, tập gym, тренировки, जिम, व्यायाम, ജിം"
        ),
        "style" to names(
            "أناقة, স্টাইল, stil, στιλ, estilo, style, स्टाइल, gaya, スタイル, സ്റ്റൈൽ, стиль, ஸ்டைல், స్టైల్, " +
            "phong cách, fashion, outfit, outfits, clothes, clothing, wardrobe, mode, moda, ropa, roupas, " +
            "kleidung, fashion ideas, мода, одежда, ファッション, 服, फैशन, कपड़े, thời trang, أزياء"
        ),
        "home" to names(
            "المنزل, বাড়ি, zuhause, σπίτι, hogar, maison, घर, rumah, 住まい, വീട്, casa, дом, வீடு, ఇల్లు, ev, " +
            "nhà cửa, home, house, home decor, decor, decoration, interior, interiors, interior design, " +
            "furniture, garden, gardening, diy, wohnung, garten, decoracion, decoracao, jardin, интерьер, " +
            "дача, dekorasi, インテリア, घर की सजावट"
        ),
        "beauty" to names(
            "schönheit, جمال, রূপচর্চা, beauty, ομορφιά, belleza, beauté, ब्यूटी, kecantikan, 美容, സൗന്ദര്യം, beleza, " +
            "красота, அழகு, అందం, güzellik, làm đẹp, skincare, skin care, makeup, make up, hair, hairstyles, " +
            "nails, cosmetics, maquillaje, maquillage, maquiagem, косметика, メイク, コスメ, मेकअप, makyaj"
        ),
        "read_later" to names(
            "للقراءة لاحقًا, পরে পড়ব, später lesen, για διάβασμα, leer después, à lire plus tard, " +
            "बाद में पढ़ें, baca nanti, あとで読む, പിന്നീട് വായിക്കാൻ, ler depois, прочитать позже, பிறகு படிக்க, " +
            "తర్వాత చదవాలి, sonra oku, đọc sau, read later, reading, reading list, articles, article, news, " +
            "blogs, essays, to read, read, artikel, articulos, noticias, artigos, actualites, nachrichten, " +
            "статьи, новости, 記事, ニュース, समाचार, लेख, berita, haberler, tin tức, أخبار, مقالات"
        ),
        "finance" to names(
            "مال, টাকাপয়সা, finanzen, οικονομικά, finanzas, finances, पैसा, keuangan, お金, സാമ്പത്തികം, " +
            "finanças, финансы, நிதி, ఆర్థికం, finans, tài chính, finance, money, investing, investment, " +
            "investments, investing ideas, stocks, budget, crypto, trading, taxes, geld, dinero, dinheiro, " +
            "argent, деньги, инвестиции, 投資, निवेश, yatırım, investasi, uang, đầu tư, استثمار"
        ),
        "music" to names(
            "موسيقى, গান, musik, μουσική, música, musique, संगीत, 音楽, സംഗീതം, музыка, இசை, సంగీతం, müzik, " +
            "âm nhạc, music, songs, song, playlist, playlists, albums, tunes, canciones, chansons, lieder, " +
            "песни, 曲, गाने, lagu, şarkılar, nhạc, أغاني, പാട്ടുകൾ, பாடல்கள், పాటలు"
        ),
        "books" to names(
            "كتب, বই, bücher, βιβλία, libros, livres, किताबें, buku, 本, പുസ്തകങ്ങൾ, livros, книги, " +
            "புத்தகங்கள், పుస్తకాలు, kitaplar, sách, books, book, novels, novel, ebooks, audiobooks, kindle, " +
            "book list, lecturas, romane, romans, 読書, 書籍, novelas, romances"
        ),
        "food_spots" to names(
            "مطاعم, খাবারের জায়গা, restaurants, φαγητό έξω, sitios para comer, bonnes adresses, " +
            "खाने की जगहें, tempat makan, お店, ഭക്ഷണ സ്ഥലങ്ങൾ, onde comer, где поесть, சாப்பிடும் இடங்கள், " +
            "తినే చోట్లు, yeme içme, quán ăn, food spots, restaurant, cafes, cafe, coffee, eats, " +
            "places to eat, eating out, dining, bars, restaurantes, essen gehen, рестораны, кафе, レストラン, カフェ, " +
            "グルメ, रेस्टोरेंट, kuliner, restoranlar, nhà hàng"
        ),
        "shopping" to names(
            "تسوّق, কেনাকাটা, shopping, αγορές, compras, शॉपिंग, belanja, 買い物, ഷോപ്പിംഗ്, покупки, ஷாப்பிங், " +
            "షాపింగ్, alışveriş, mua sắm, shop, wishlist, wish list, to buy, buy, products, deals, purchases, " +
            "einkaufen, wunschliste, lista de deseos, lista de desejos, achats, хочу купить, 欲しいもの, ほしい物, " +
            "खरीदारी, istek listesi"
        ),
        "work" to names(
            "عمل, কাজ, arbeit, δουλειά, trabajo, travail, काम, kerja, 仕事, ജോലി, trabalho, работа, வேலை, పని, " +
            "i̇ş, công việc, work, job, jobs, career, office, business, job search, empleo, emprego, emploi, " +
            "büro, карьера, бизнес, 転職, नौकरी, pekerjaan, kariyer, việc làm, وظائف"
        ),
        "ideas" to names(
            "أفكار, আইডিয়া, ideen, ιδέες, ideas, idées, आइडिया, ide, アイデア, ആശയങ്ങൾ, ideias, идеи, யோசனைகள், " +
            "ఐడియాలు, fikirler, ý tưởng, idea, inspiration, inspo, moodboard, inspiracion, inspiracao, " +
            "вдохновение, インスピレーション, inspirasi, ilham, cảm hứng"
        ),
        "watch" to names(
            "للمشاهدة, দেখব, zum anschauen, για να δω, para ver, à regarder, देखना है, tontonan, 観たいもの, " +
            "കാണാൻ, para assistir, посмотреть, பார்க்க, చూడాలి, i̇zlenecekler, để xem, watch, movies, movie, " +
            "films, film, shows, tv, tv shows, series, videos, video, watchlist, watch list, to watch, " +
            "watch later, anime, cinema, documentaries, peliculas, pelis, filme, filmes, serien, кино, " +
            "фильмы, сериалы, видео, 映画, ドラマ, アニメ, 動画, फिल्में, फ़िल्में, वीडियो, filmler, diziler, phim, " +
            "أفلام, സിനിമ, സിനിമകൾ, படங்கள், திரைப்படங்கள், సినిమాలు, সিনেমা"
        ),
        "learning" to names(
            "تعلّم, শেখা, lernen, μάθηση, aprender, apprendre, सीखना, belajar, 学び, പഠനം, учёба, கற்றல், " +
            "నేర్చుకోవడం, öğrenme, học tập, learning, learn, study, studies, courses, course, tutorials, " +
            "education, school, college, university, estudio, estudios, estudos, cursos, etudes, cours, " +
            "studium, курсы, 勉強, 学習, पढ़ाई, kursus, kurslar, eğitim, khóa học, دراسة"
        ),
        "health" to names(
            "صحة, স্বাস্থ্য, gesundheit, υγεία, salud, santé, सेहत, kesehatan, 健康, ആരോഗ്യം, saúde, здоровье, " +
            "ஆரோக்கியம், ఆరోగ్యం, sağlık, sức khỏe, health, wellness, wellbeing, medical, mental health, " +
            "nutrition, diet, medizin, bienestar, bem estar, bien etre, медицина, ダイエット, स्वास्थ्य, diyet"
        ),
        "docs" to names(
            "مستندات, ডকুমেন্ট, dokumente, έγγραφα, documentos, documents, दस्तावेज़, dokumen, 書類, രേഖകൾ, " +
            "документы, ஆவணங்கள், డాక్యుమెంట్‌లు, belgeler, tài liệu, docs, document, papers, paperwork, " +
            "pdfs, files, manuals, papeles, dateien, dosya, файлы, ファイル"
        ),
        "tech" to names(
            "تقنية, প্রযুক্তি, technik, τεχνολογία, tecnología, tech, टेक, teknologi, テック, ടെക്, техника, " +
            "தொழில்நுட்பம், టెక్, teknoloji, công nghệ, technology, coding, code, programming, software, dev, " +
            "development, developer, gadgets, apps, ai, computers, programacion, programacao, programmation, " +
            "programmierung, программирование, プログラミング, 技術, प्रोग्रामिंग, yazılım, pemrograman, lập trình, " +
            "برمجة"
        ),
        "design" to names(
            "تصميم, ডিজাইন, design, σχέδιο, diseño, डिज़ाइन, desain, デザイン, ഡിസൈൻ, дизайн, டிசைன், డిజైన్, " +
            "tasarım, thiết kế, graphic design, typography, fonts, ui, ux, ui ux, logos, art, grafik, arte, " +
            "графика, sanat"
        ),
        "gifts" to names(
            "هدايا, উপহার, geschenke, δώρα, regalos, cadeaux, तोहफ़े, hadiah, ギフト, സമ്മാനങ്ങൾ, presentes, " +
            "подарки, பரிசுகள், బహుమతులు, hediyeler, quà tặng, gifts, gift, gift ideas, presents, " +
            "present ideas, christmas, birthday, birthdays, geschenkideen, ideas de regalos, idees cadeaux, " +
            "プレゼント, gift list, quà"
        ),
        "places" to names(
            "أماكن, জায়গা, orte, μέρη, lugares, lieux, जगहें, tempat, 場所, സ്ഥലങ്ങൾ, места, இடங்கள், " +
            "ప్రదేశాలు, yerler, địa điểm, places, place, spots, maps, places to visit, places to go, visit, " +
            "sights, sehenswürdigkeiten, 観光, 行きたい場所, gezilecek yerler, địa điểm du lịch"
        ),
        "kids" to names(
            "أطفال, বাচ্চারা, kinder, παιδιά, niños, enfants, बच्चे, anak-anak, 子ども, കുട്ടികൾ, crianças, " +
            "дети, குழந்தைகள், పిల్లలు, çocuklar, trẻ em, kids, kid, children, baby, parenting, toddler, " +
            "bebe, babys, bambini, малыш, 育児, 赤ちゃん, बच्चा, bayi, bebek, em bé"
        )
    )

    /** Split into words the way a collection's name is, so "jalan-jalan" matches. */
    private val BY_NAME: Map<String, String> = buildMap {
        NAMES.forEach { (topic, names) ->
            names.forEach { name -> putIfAbsent(WORD.findAll(fold(name)).joinToString(" ") { it.value }, topic) }
        }
    }
    private val MAX_WORDS = BY_NAME.keys.maxOf { it.count { c -> c == ' ' } + 1 }

    // One character is too little to look for inside a word: 本 is in 日本.
    private val JAPANESE = BY_NAME.keys.filter { it.length >= 2 && it.all(::isJapanese) }.sortedByDescending { it.length }

    private val JAPANESE_FILLER =
        names("観たい, 見たい, 読みたい, 作りたい, 行きたい, 欲しい, お気に入り, リスト, まとめ, メモ, もの, 私, 用, の").map(::fold)

    /** Words that don't narrow a name down. */
    private val FILLER = names(
        "my, our, the, a, an, to, for, of, and, in, on, i, want, see, do, try, list, lists, stuff, things, " +
            "collection, saved, saves, favorite, favorites, favourite, favourites, best, good, great, cool, " +
            "new, all, other, more, misc, links, later, mi, mis, mes, mon, ma, meine, mein, meus, minhas, " +
            "minha, meu, de, del, des, du, la, le, les, los, las, el, die, der, das, und, y, et, e, para, " +
            "pour, von, zu, мои, моя, और, मेरे, मेरी, मेरा, के, की, saya, untuk, benim, icin, cua, toi"
    ).map(::fold).toSet()
}
