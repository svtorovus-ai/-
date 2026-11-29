package ua.callnotes.core

/**
 * Локальні «тези» без нейромережі: вибираємо речення, де є домовленості, дати/час,
 * гроші, адреси, номери, доручення. Не ChatGPT, але головне витягує і нікуди не стукає.
 */
object KeyPoints {
    data class Seg(val t0Ms: Long, val t1Ms: Long, val text: String)

    private val cues: List<Pair<Regex, Int>> = listOf(
        // домовленості / доручення
        "домовил|домовим|домовлен|договорил|договорим|договор" to 4,
        "треба|потрібно|необхідно|нужно|надо|мусиш|маєш|должен|должна" to 2,
        "зроблю|зробиш|зробимо|зробіть|сделаю|сделаешь|сделаем|сделайте" to 3,
        "передзвон|перезвон|наберу|наберіть|подзвоню|позвоню|напиш|скину|скинь|відправ|отправ|надішл|пришл" to 3,
        "нагадай|напомни|не забудь|обов.язково|обязательно|терміново|срочно" to 3,
        "зустрі|встреч|приїд|приед|прийд|заберу|забери|привез|відвез|отвез" to 3,
        // гроші
        "грн|гривн|гривен|гривень|долар|доллар|бакс|євро|евро|\\$|€|оплат|заплат|переказ|перевед|переведу|рахун|счет|счёт|борг|долг|аванс|ціна|цена|вартість|стоимость" to 4,
        // час і дати
        "завтра|сьогодні|сегодня|післязавтра|послезавтра|вчора|вчера" to 2,
        "понеділ|вівтор|серед|четвер|п.ятниц|пятниц|субот|неділ|воскресен|понедельн|вторник|сред[ау]" to 2,
        "січ|лют|берез|квіт|трав|черв|лип|серп|верес|жовт|листоп|груд|январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр" to 1,
        "о \\d|в \\d|\\d{1,2}[:.]\\d{2}|годин[іиу]|часов|ранку|утра|вечор|обід|обед" to 2,
        // адреси / контакти
        "вулиц|улиц|вул\\.|ул\\.|проспект|адрес|будинок|дом |квартир|під.їзд|подъезд|поверх|этаж" to 3,
        "\\+?\\d[\\d\\- ]{8,}" to 3,
        // рішення
        "вирішил|решил|згоден|згодна|согласен|согласна|підтвердж|подтверж|скасу|отмен|перенос|перенес" to 3,
    ).map { (re, w) -> Regex(re, RegexOption.IGNORE_CASE) to w }

    private val digits = Regex("\\d+")
    // НЕ \W: у Java воно вважає кирилицю «не літерами»
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")
    private val filler = Regex("^(ага|угу|так|да|ну|ок|окей|алло|ало|привіт|привет|па|бувай|пока|дякую|спасибо)[.!,? ]*$", RegexOption.IGNORE_CASE)

    fun extract(segs: List<Seg>, maxPoints: Int = 0): List<Seg> {
        val clean = segs.map { it.copy(text = it.text.trim()) }
            .filter { it.text.length >= 12 && !filler.matches(it.text) }
        if (clean.isEmpty()) return emptyList()
        val limit = if (maxPoints > 0) maxPoints else (3 + clean.size / 15).coerceAtMost(12)

        val scored = clean.mapIndexed { i, s ->
            var score = 0
            cues.forEach { (re, w) -> if (re.containsMatchIn(s.text)) score += w }
            if (digits.containsMatchIn(s.text)) score += 1
            if (s.text.length > 60) score += 1
            Triple(i, s, score)
        }.filter { it.third >= 3 }

        val picked = scored.sortedByDescending { it.third }.take(limit).sortedBy { it.first }.map { it.second }
        // прибираємо майже-дублікати (whisper любить повторюватись)
        val out = mutableListOf<Seg>()
        for (p in picked) {
            if (out.none { similar(it.text, p.text) }) out += p
        }
        return out
    }

    private fun similar(a: String, b: String): Boolean {
        val wa = a.lowercase().split(nonWord).filter { it.length > 2 }.toSet()
        val wb = b.lowercase().split(nonWord).filter { it.length > 2 }.toSet()
        if (wa.isEmpty() || wb.isEmpty()) return false
        val inter = wa.intersect(wb).size.toDouble()
        return inter / minOf(wa.size, wb.size) > 0.8
    }
}
