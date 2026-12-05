package com.admtechnics.werkbon

import java.time.LocalDate

internal data class TeamHoliday(val country: String, val label: String)

/** Mirrors the informational BE/NL holiday list of the existing staff portal. */
internal fun teamEaster(year: Int): LocalDate {
    val a = year % 19; val b = year / 100; val c = year % 100
    val d = b / 4; val e = b % 4; val f = (b + 8) / 25; val g = (b - f + 1) / 3
    val h = (19 * a + b - d - g + 15) % 30
    val i = c / 4; val k = c % 4; val l = (32 + 2 * e + 2 * i - h - k + 7) % 7
    val m = (a + 11 * h + 22 * l) / 451
    val n = h + l - 7 * m + 114
    return LocalDate.of(year, n / 31, n % 31 + 1)
}

internal fun teamHolidays(year: Int): Map<LocalDate, List<TeamHoliday>> {
    val result = linkedMapOf<LocalDate, MutableList<TeamHoliday>>()
    fun add(date: LocalDate, country: String, label: String) {
        result.getOrPut(date) { mutableListOf() }.add(TeamHoliday(country, label))
    }
    fun fixed(month: Int, day: Int, country: String, label: String) =
        add(LocalDate.of(year, month, day), country, label)
    val easter = teamEaster(year)
    fixed(1,1,"BE","Yılbaşı"); fixed(5,1,"BE","İşçi Bayramı"); fixed(7,21,"BE","Ulusal bayram")
    fixed(8,15,"BE","Meryem'in göğe kabulü"); fixed(11,1,"BE","Azizler Günü")
    fixed(11,11,"BE","Ateşkes Günü"); fixed(12,25,"BE","Noel")
    add(easter.plusDays(1),"BE","Paskalya Pazartesisi")
    add(easter.plusDays(39),"BE","Göğe Yükseliş")
    add(easter.plusDays(50),"BE","Pentekost Pazartesisi")
    fixed(1,1,"NL","Yılbaşı"); fixed(5,5,"NL","Kurtuluş Günü"); fixed(12,25,"NL","Noel"); fixed(12,26,"NL","Noel'in ikinci günü")
    val king = LocalDate.of(year,4,27)
    add(if (king.dayOfWeek.value == 7) king.minusDays(1) else king,"NL","Kral Günü")
    add(easter.minusDays(2),"NL","Kutsal Cuma"); add(easter,"NL","Paskalya")
    add(easter.plusDays(1),"NL","Paskalya Pazartesisi"); add(easter.plusDays(39),"NL","Göğe Yükseliş")
    add(easter.plusDays(49),"NL","Pentekost"); add(easter.plusDays(50),"NL","Pentekost Pazartesisi")
    return result
}
