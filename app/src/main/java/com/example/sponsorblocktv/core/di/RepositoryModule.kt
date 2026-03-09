package com.example.sponsorblocktv.core.di

import com.example.sponsorblocktv.data.lounge.LoungeSessionControllerImpl
import com.example.sponsorblocktv.data.network.SponsorBlockApiClient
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
}
