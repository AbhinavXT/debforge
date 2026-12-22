package com.abhinavxt.debforge.di

import com.abhinavxt.debforge.data.subscriptions.ObserveCheckNow
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ObserveModule {
    // TODO(M42.3 T2): bind to SubscriptionChecker.checkOne(id) once it lands; until then "Check now" does nothing.
    @Provides
    @Singleton
    fun provideObserveCheckNow(): ObserveCheckNow = ObserveCheckNow { }
}
