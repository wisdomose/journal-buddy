package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.FxRatesDto
import com.wisdomose.journalbuddy.api.models.ProblemDto

interface FxRatesApi {
    /**
     * GET api/v1/fx-rates
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: A date isn't YYYY-MM-DD, `from` is after `to`, or the range is over 31 days
     *  - 401: No session, or it has ended
     *
     * @param from First date (YYYY-MM-DD), inclusive. Defaults to 6 days before &#x60;to&#x60;. (optional)
     * @param to Last date (YYYY-MM-DD), inclusive. Defaults to today (UTC). (optional)
     * @return [FxRatesDto]
     */
    @GET("api/v1/fx-rates")
    suspend fun fxRatesList(@Query("from") from: kotlin.String? = null, @Query("to") to: kotlin.String? = null): Response<FxRatesDto>

}
