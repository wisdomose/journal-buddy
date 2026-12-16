package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.SyncDto

interface SyncApi {
    /**
     * GET api/v1/sync
     * Everything changed or deleted since a cursor
     * For the app&#39;s offline copy (PLAN.md §9). Leave &#x60;since&#x60; out for a first sync. Each changed thing is sent whole and current; deleted things are listed in &#x60;deleted&#x60;. Keep calling with the returned cursor while &#x60;hasMore&#x60; is true, then store the cursor for next time.
     * Responses:
     *  - 200: 
     *  - 400: bad_cursor: the cursor was not one this endpoint returned
     *  - 401: No session, or it has ended
     *
     * @param since The cursor the last sync returned; left out, everything is sent (a first sync) (optional)
     * @param limit Changed rows read per page (a trade&#39;s exits, checks and so on count one each) (optional, default to 500L)
     * @return [SyncDto]
     */
    @GET("api/v1/sync")
    suspend fun syncChanges(@Query("since") since: kotlin.String? = null, @Query("limit") limit: kotlin.Long? = 500L): Response<SyncDto>

}
