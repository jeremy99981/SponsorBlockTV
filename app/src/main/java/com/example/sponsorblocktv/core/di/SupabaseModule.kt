package com.example.sponsorblocktv.core.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.gotrue.Auth
import io.github.jan.supabase.postgrest.Postgrest
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SupabaseModule {

    @Provides
    @Singleton
    fun provideSupabaseClient(): SupabaseClient {
        return createSupabaseClient(
            supabaseUrl = "https://mhmhlahnwclxylxvtyvy.supabase.co",
            supabaseKey = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6Im1obWhsYWhud2NseHlseHZ0eXZ5Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3NzMwOTI3ODgsImV4cCI6MjA4ODY2ODc4OH0.uLYHxiVGWwYuZHNLVPcbMAK6BsbPGxO9AVylyB8OBCU"
        ) {
            install(Postgrest)
            install(Auth)
        }
    }
}
