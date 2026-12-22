package com.abhinavxt.debforge.di

import com.abhinavxt.debforge.data.subscriptions.ObserveCheckNow
import com.abhinavxt.debforge.download.follow.SubscriptionChecker
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ObserveModule {
    /** "Check now" runs one source through the same checker as the periodic job (ignores its interval, respects pause and the blocked back-off). */
    @Provides
    @Singleton
    fun provideObserveCheckNow(checker: SubscriptionChecker): ObserveCheckNow = ObserveCheckNow { id -> checker.checkOne(id) }
}
