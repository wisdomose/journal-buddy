package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.SearchDto

interface SearchApi {
    /**
     * GET api/v1/search
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: bad_query: no letters or digits to search for
     *  - 401: No session, or it has ended
     *
     * @param q Words to find; each matches as a prefix (\&quot;mov\&quot; finds \&quot;moved\&quot;)
     * @param limit Most results per section (optional, default to 20L)
     * @return [SearchDto]
     */
    @GET("api/v1/search")
    suspend fun searchSearch(@Query("q") q: kotlin.String, @Query("limit") limit: kotlin.Long? = 20L): Response<SearchDto>

}
