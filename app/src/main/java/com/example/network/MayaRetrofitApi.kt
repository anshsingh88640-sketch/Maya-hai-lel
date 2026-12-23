package com.example.network

import com.squareup.moshi.Json
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import java.util.concurrent.TimeUnit

data class GitHubUserProfile(
    val login: String = "",
    val name: String? = null,
    @Json(name = "html_url") val htmlUrl: String = ""
)

interface GitHubRetrofitService {
    @GET("user")
    suspend fun getAuthenticatedUser(
        @Header("Authorization") bearerToken: String,
        @Header("Accept") accept: String = "application/vnd.github+json"
    ): Response<GitHubUserProfile>
}

/**
 * Production OkHttp + Retrofit + Moshi networking stack for Maya AI REST integrations.
 */
object MayaRetrofitFactory {

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    val okHttpClient: OkHttpClient by lazy {
        val logger = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(logger)
            .build()
    }

    val githubService: GitHubRetrofitService by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.github.com/")
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(GitHubRetrofitService::class.java)
    }
}
