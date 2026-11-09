package com.birkneo.Renai.di

/** Safely publishes one lazily-created application-scoped dependency across threads. */
internal class SingletonSlot<T : Any> {
    @Volatile
    private var instance: T? = null

    fun getOrCreate(factory: () -> T): T {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: factory().also { instance = it }
        }
    }
}
