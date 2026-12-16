package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.CreateImportDto
import com.wisdomose.journalbuddy.api.models.ImportDto
import com.wisdomose.journalbuddy.api.models.ImportUploadDto
import com.wisdomose.journalbuddy.api.models.ProblemDto

interface ImportsApi {
    /**
     * POST api/v1/imports
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param createImportDto 
     * @return [ImportUploadDto]
     */
    @POST("api/v1/imports")
    suspend fun importsCreate(@Body createImportDto: CreateImportDto): Response<ImportUploadDto>

    /**
     * GET api/v1/imports/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [ImportDto]
     */
    @GET("api/v1/imports/{id}")
    suspend fun importsGet(@Path("id") id: kotlin.String): Response<ImportDto>

    /**
     * POST api/v1/imports/{id}/start
     * 
     * 
     * Responses:
     *  - 202: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: The file isn't uploaded, or not at the size given
     *
     * @param id 
     * @return [ImportDto]
     */
    @POST("api/v1/imports/{id}/start")
    suspend fun importsStart(@Path("id") id: kotlin.String): Response<ImportDto>

    /**
     * POST api/v1/imports/{id}/undo
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: The import hasn't finished
     *
     * @param id 
     * @return [ImportDto]
     */
    @POST("api/v1/imports/{id}/undo")
    suspend fun importsUndo(@Path("id") id: kotlin.String): Response<ImportDto>

}
