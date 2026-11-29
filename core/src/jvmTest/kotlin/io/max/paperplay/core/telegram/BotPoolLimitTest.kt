package io.max.paperplay.core.telegram

import io.max.paperplay.core.app.SecretStore
import io.max.paperplay.core.backup.SecretKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

class BotPoolLimitTest {
    @Test fun refusesABotPastTheLimit() = runBlocking {
        val store = mutableMapOf<String, String>()
        val secrets = object : SecretStore {
            override fun get(key: String) = store[key]
            override fun put(key: String, value: String) { store[key] = value }
            override fun remove(key: String) { store.remove(key) }
        }
        val full = (1..MAX_EXTRA_BOTS).map { "1000$it:${"a".repeat(30)}" }
        secrets.put(SecretKeys.EXTRA_BOTS, full.joinToString(",", "[", "]") { "\"$it\"" })
        // Telegram is never asked: the limit is checked first.
        val pool = BotPool(CoroutineScope(Dispatchers.Default), secrets, { _, _ -> error("not asked") }, { null }, { null }, { _, _ -> null })
        val why = pool.add("99999:${"b".repeat(30)}")
        assertTrue(why?.contains("up to ${MAX_EXTRA_BOTS + 1} bots") == true, "got $why")
    }
}
