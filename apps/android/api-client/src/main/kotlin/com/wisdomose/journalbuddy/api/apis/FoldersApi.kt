package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.CreateFolderDto
import com.wisdomose.journalbuddy.api.models.FolderConflictDto
import com.wisdomose.journalbuddy.api.models.FolderDto
import com.wisdomose.journalbuddy.api.models.FolderPageDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.ReorderFoldersDto
import com.wisdomose.journalbuddy.api.models.UpdateFolderDto

interface FoldersApi {
    /**
     * POST api/v1/folders
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param createFolderDto 
     * @return [FolderDto]
     */
    @POST("api/v1/folders")
    suspend fun foldersCreate(@Body createFolderDto: CreateFolderDto): Response<FolderDto>

    /**
     * DELETE api/v1/folders/{id}
     * 
     * 
     * Responses:
     *  - 204: Removed; its trades are untouched
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [Unit]
     */
    @DELETE("api/v1/folders/{id}")
    suspend fun foldersDelete(@Path("id") id: kotlin.String): Response<Unit>

    /**
     * GET api/v1/folders/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [FolderDto]
     */
    @GET("api/v1/folders/{id}")
    suspend fun foldersGet(@Path("id") id: kotlin.String): Response<FolderDto>

    /**
     * GET api/v1/folders
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *
     * @param limit  (optional, default to 50L)
     * @param cursor nextCursor from the previous page (optional)
     * @return [FolderPageDto]
     */
    @GET("api/v1/folders")
    suspend fun foldersList(@Query("limit") limit: kotlin.Long? = 50L, @Query("cursor") cursor: kotlin.String? = null): Response<FolderPageDto>

    /**
     * POST api/v1/folders/reorder
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param reorderFoldersDto 
     * @return [kotlin.collections.List<FolderDto>]
     */
    @POST("api/v1/folders/reorder")
    suspend fun foldersReorder(@Body reorderFoldersDto: ReorderFoldersDto): Response<kotlin.collections.List<FolderDto>>

    /**
     * PATCH api/v1/folders/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param id 
     * @param updateFolderDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [FolderDto]
     */
    @PATCH("api/v1/folders/{id}")
    suspend fun foldersUpdate(@Path("id") id: kotlin.String, @Body updateFolderDto: UpdateFolderDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<FolderDto>

}
