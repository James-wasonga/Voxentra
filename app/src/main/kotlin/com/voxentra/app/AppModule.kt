package com.voxentra.app

import com.voxentra.core.security.TransactionSession
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /** One transaction session per process; the mutex inside prevents concurrent handoffs. */
    @Provides @Singleton
    fun transactionSession(): TransactionSession = TransactionSession()
}
