package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.ScreenshotConflictDto
import com.wisdomose.journalbuddy.api.models.ScreenshotDto
import com.wisdomose.journalbuddy.api.models.ScreenshotUploadDto
import com.wisdomose.journalbuddy.api.models.ScreenshotUploadRequestDto
import com.wisdomose.journalbuddy.api.models.UpdateScreenshotDto

interface ScreenshotsApi {
    /**
     * POST api/v1/trades/{tradeId}/screenshots/{id}/confirm
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: upload_missing, upload_size_mismatch or not_an_image
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param tradeId 
     * @param id 
     * @return [ScreenshotDto]
     */
    @POST("api/v1/trades/{tradeId}/screenshots/{id}/confirm")
    suspend fun screenshotsConfirm(@Path("tradeId") tradeId: kotlin.String, @Path("id") id: kotlin.String): Response<ScreenshotDto>

    /**
     * DELETE api/v1/trades/{tradeId}/screenshots/{id}
     * 
     * 
     * Responses:
     *  - 204: Removed
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param tradeId 
     * @param id 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [Unit]
     */
    @DELETE("api/v1/trades/{tradeId}/screenshots/{id}")
    suspend fun screenshotsDelete(@Path("tradeId") tradeId: kotlin.String, @Path("id") id: kotlin.String, @Header("If-Match") ifMatch: kotlin.String? = null): Response<Unit>

    /**
     * PATCH api/v1/trades/{tradeId}/screenshots/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param tradeId 
     * @param id 
     * @param updateScreenshotDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [ScreenshotDto]
     */
    @PATCH("api/v1/trades/{tradeId}/screenshots/{id}")
    suspend fun screenshotsUpdate(@Path("tradeId") tradeId: kotlin.String, @Path("id") id: kotlin.String, @Body updateScreenshotDto: UpdateScreenshotDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<ScreenshotDto>

    /**
     * POST api/v1/trades/{tradeId}/screenshots/upload-url
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: screenshot_ready: already uploaded and confirmed
     *
     * @param tradeId 
     * @param screenshotUploadRequestDto 
     * @return [ScreenshotUploadDto]
     */
    @POST("api/v1/trades/{tradeId}/screenshots/upload-url")
    suspend fun screenshotsUploadUrl(@Path("tradeId") tradeId: kotlin.String, @Body screenshotUploadRequestDto: ScreenshotUploadRequestDto): Response<ScreenshotUploadDto>

}
