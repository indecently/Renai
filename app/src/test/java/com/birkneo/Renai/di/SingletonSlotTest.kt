package com.birkneo.Renai.di

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SingletonSlotTest {
    @Test
    fun concurrentColdAccessCreatesAndPublishesOneInstance() {
        val slot = SingletonSlot<Any>()
        val factoryCalls = AtomicInteger(0)
        val ready = CountDownLatch(24)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(24)
        val instances = Collections.synchronizedList(mutableListOf<Any>())

        try {
            val futures = (0 until 24).map {
                pool.submit {
                    ready.countDown()
                    check(start.await(2, TimeUnit.SECONDS))
                    instances += slot.getOrCreate {
                        factoryCalls.incrementAndGet()
                        Any()
                    }
                }
            }
            check(ready.await(2, TimeUnit.SECONDS))
            start.countDown()
            futures.forEach { it.get(2, TimeUnit.SECONDS) }

            assertEquals(1, factoryCalls.get())
            assertEquals(24, instances.size)
            instances.drop(1).forEach { assertSame(instances.first(), it) }
        } finally {
            start.countDown()
            pool.shutdownNow()
        }
    }
}
