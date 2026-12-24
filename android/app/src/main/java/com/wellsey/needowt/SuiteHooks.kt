package com.wellsey.needowt

import android.content.Context

/** What this app adds to its link with Knock-Off. Suite.java checks who's asking. */
object SuiteHooks : SuiteBase() {
    override fun searches() = true

    override fun search(ctx: Context, text: String): List<Suite.Hit> {
        Store.init(ctx)
        return Store.state?.lists.orEmpty().flatMap { l ->
            (l.open + l.done).filter { it.name.contains(text, ignoreCase = true) || it.note.contains(text, ignoreCase = true) }.map { l to it }
        }.take(20).map { (l, i) -> Suite.Hit(i.name, l.name, i.at, MainActivity.show(ctx, l.id)) }
    }
}
