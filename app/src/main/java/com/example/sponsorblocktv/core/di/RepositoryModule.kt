package com.example.sponsorblocktv.core.di

import com.example.sponsorblocktv.data.lounge.LoungeSessionControllerImpl
import com.example.sponsorblocktv.data.network.SponsorBlockApiClient
import com.example.sponsorblocktv.data.repository.AuthRepositoryImpl
import com.example.sponsorblocktv.data.repository.HistoryRepositoryImpl
import com.example.sponsorblocktv.domain.repository.AuthRepository
import com.example.sponsorblocktv.domain.repository.HistoryRepository
import com.example.sponsorblocktv.domain.repository.LoungeSessionController
import com.example.sponsorblocktv.domain.repository.SponsorBlockRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    abstract fun bindSponsorBlockRepository(
        impl: SponsorBlockApiClient
    ): SponsorBlockRepository

    @Binds
    abstract fun bindLoungeSessionController(
        impl: LoungeSessionControllerImpl
    ): LoungeSessionController

    @Binds
    abstract fun bindAuthRepository(
        impl: AuthRepositoryImpl
    ): AuthRepository

    @Binds
    abstract fun bindHistoryRepository(
        impl: HistoryRepositoryImpl
    ): HistoryRepository
}
