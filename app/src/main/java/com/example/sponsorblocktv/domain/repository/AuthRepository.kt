package com.example.sponsorblocktv.domain.repository

interface AuthRepository {
    suspend fun signUp(email: String, password: String): Result<Unit>
    suspend fun signIn(email: String, password: String): Result<Unit>
    suspend fun signOut(): Result<Unit>
    fun isUserLoggedIn(): kotlinx.coroutines.flow.Flow<Boolean>
    fun currentUserEmail(): kotlinx.coroutines.flow.Flow<String?>
}
