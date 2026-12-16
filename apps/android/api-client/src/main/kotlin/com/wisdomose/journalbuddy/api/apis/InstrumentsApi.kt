package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.CreateInstrumentDto
import com.wisdomose.journalbuddy.api.models.InstrumentConflictDto
import com.wisdomose.journalbuddy.api.models.InstrumentDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.UpdateInstrumentDto

interface InstrumentsApi {
    /**
     * POST api/v1/instruments
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 409: instrument_exists: the user already has this symbol
     *
     * @param createInstrumentDto 
     * @return [InstrumentDto]
     */
    @POST("api/v1/instruments")
    suspend fun instrumentsCreate(@Body createInstrumentDto: CreateInstrumentDto): Response<InstrumentDto>

    /**
     * GET api/v1/instruments
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *
     * @return [kotlin.collections.List<InstrumentDto>]
     */
    @GET("api/v1/instruments")
    suspend fun instrumentsList(): Response<kotlin.collections.List<InstrumentDto>>

    /**
     * PATCH api/v1/instruments/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param id 
     * @param updateInstrumentDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [InstrumentDto]
     */
    @PATCH("api/v1/instruments/{id}")
    suspend fun instrumentsUpdate(@Path("id") id: kotlin.String, @Body updateInstrumentDto: UpdateInstrumentDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<InstrumentDto>

}
