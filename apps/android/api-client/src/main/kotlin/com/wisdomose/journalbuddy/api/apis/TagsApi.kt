package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.CreateTagDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.ReorderTagsDto
import com.wisdomose.journalbuddy.api.models.TagConflictDto
import com.wisdomose.journalbuddy.api.models.TagDto
import com.wisdomose.journalbuddy.api.models.TagPageDto
import com.wisdomose.journalbuddy.api.models.UpdateTagDto

interface TagsApi {
    /**
     * POST api/v1/tags
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 401: No session, or it has ended
     *  - 409: tag_exists
     *
     * @param createTagDto 
     * @return [TagDto]
     */
    @POST("api/v1/tags")
    suspend fun tagsCreate(@Body createTagDto: CreateTagDto): Response<TagDto>

    /**
     * DELETE api/v1/tags/{id}
     * 
     * 
     * Responses:
     *  - 204: Removed
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [Unit]
     */
    @DELETE("api/v1/tags/{id}")
    suspend fun tagsDelete(@Path("id") id: kotlin.String): Response<Unit>


    /**
    * enum for parameter kind
    */
    @Serializable
    enum class KindTagsList(val value: kotlin.String) {
            @SerialName(value = "mood") mood("mood"),
            @SerialName(value = "mistake") mistake("mistake"),
    }

    /**
     * GET api/v1/tags
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *
     * @param limit  (optional, default to 50L)
     * @param cursor nextCursor from the previous page (optional)
     * @param kind  (optional)
     * @return [TagPageDto]
     */
    @GET("api/v1/tags")
    suspend fun tagsList(@Query("limit") limit: kotlin.Long? = 50L, @Query("cursor") cursor: kotlin.String? = null, @Query("kind") kind: KindTagsList? = null): Response<TagPageDto>

    /**
     * POST api/v1/tags/reorder
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param reorderTagsDto 
     * @return [kotlin.collections.List<TagDto>]
     */
    @POST("api/v1/tags/reorder")
    suspend fun tagsReorder(@Body reorderTagsDto: ReorderTagsDto): Response<kotlin.collections.List<TagDto>>

    /**
     * PATCH api/v1/tags/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param id 
     * @param updateTagDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [TagDto]
     */
    @PATCH("api/v1/tags/{id}")
    suspend fun tagsUpdate(@Path("id") id: kotlin.String, @Body updateTagDto: UpdateTagDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<TagDto>

}
