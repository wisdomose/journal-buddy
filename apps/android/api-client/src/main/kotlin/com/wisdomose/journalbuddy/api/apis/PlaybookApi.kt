package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.CreateRuleDto
import com.wisdomose.journalbuddy.api.models.CreateSetupDto
import com.wisdomose.journalbuddy.api.models.CreateVariantDto
import com.wisdomose.journalbuddy.api.models.DeleteOutcomeDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.ReorderRulesDto
import com.wisdomose.journalbuddy.api.models.RuleConflictDto
import com.wisdomose.journalbuddy.api.models.RuleDto
import com.wisdomose.journalbuddy.api.models.SetupConflictDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.SetupPageDto
import com.wisdomose.journalbuddy.api.models.UpdateRuleDto
import com.wisdomose.journalbuddy.api.models.UpdateSetupDto
import com.wisdomose.journalbuddy.api.models.UpdateVariantDto
import com.wisdomose.journalbuddy.api.models.VariantConflictDto
import com.wisdomose.journalbuddy.api.models.VariantDto

interface PlaybookApi {
    /**
     * POST api/v1/setups/{setupId}/variants
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param setupId 
     * @param createVariantDto 
     * @return [VariantDto]
     */
    @POST("api/v1/setups/{setupId}/variants")
    suspend fun setupVariantsCreate(@Path("setupId") setupId: kotlin.String, @Body createVariantDto: CreateVariantDto): Response<VariantDto>

    /**
     * GET api/v1/setups/{setupId}/variants
     * 
     * 
     * Responses:
     *  - 200: By key
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param setupId 
     * @return [kotlin.collections.List<VariantDto>]
     */
    @GET("api/v1/setups/{setupId}/variants")
    suspend fun setupVariantsList(@Path("setupId") setupId: kotlin.String): Response<kotlin.collections.List<VariantDto>>

    /**
     * POST api/v1/setups/{id}/rules
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @param createRuleDto 
     * @return [RuleDto]
     */
    @POST("api/v1/setups/{id}/rules")
    suspend fun setupsAddRule(@Path("id") id: kotlin.String, @Body createRuleDto: CreateRuleDto): Response<RuleDto>

    /**
     * POST api/v1/setups
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param createSetupDto 
     * @return [SetupDto]
     */
    @POST("api/v1/setups")
    suspend fun setupsCreate(@Body createSetupDto: CreateSetupDto): Response<SetupDto>

    /**
     * DELETE api/v1/setups/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param id 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [DeleteOutcomeDto]
     */
    @DELETE("api/v1/setups/{id}")
    suspend fun setupsDelete(@Path("id") id: kotlin.String, @Header("If-Match") ifMatch: kotlin.String? = null): Response<DeleteOutcomeDto>

    /**
     * DELETE api/v1/setups/{id}/rules/{ruleId}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @param ruleId 
     * @return [DeleteOutcomeDto]
     */
    @DELETE("api/v1/setups/{id}/rules/{ruleId}")
    suspend fun setupsDeleteRule(@Path("id") id: kotlin.String, @Path("ruleId") ruleId: kotlin.String): Response<DeleteOutcomeDto>

    /**
     * GET api/v1/setups/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [SetupDto]
     */
    @GET("api/v1/setups/{id}")
    suspend fun setupsGet(@Path("id") id: kotlin.String): Response<SetupDto>

    /**
     * GET api/v1/setups
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *
     * @param limit  (optional, default to 50L)
     * @param cursor nextCursor from the previous page (optional)
     * @param includeArchived Include archived setups (optional)
     * @return [SetupPageDto]
     */
    @GET("api/v1/setups")
    suspend fun setupsList(@Query("limit") limit: kotlin.Long? = 50L, @Query("cursor") cursor: kotlin.String? = null, @Query("includeArchived") includeArchived: kotlin.Boolean? = null): Response<SetupPageDto>

    /**
     * POST api/v1/setups/{id}/rules/reorder
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: rule_ids_mismatch: the list isn't exactly the setup's rules
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @param reorderRulesDto 
     * @return [kotlin.collections.List<RuleDto>]
     */
    @POST("api/v1/setups/{id}/rules/reorder")
    suspend fun setupsReorderRules(@Path("id") id: kotlin.String, @Body reorderRulesDto: ReorderRulesDto): Response<kotlin.collections.List<RuleDto>>

    /**
     * GET api/v1/setups/{id}/rules
     * 
     * 
     * Responses:
     *  - 200: By position
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [kotlin.collections.List<RuleDto>]
     */
    @GET("api/v1/setups/{id}/rules")
    suspend fun setupsRules(@Path("id") id: kotlin.String): Response<kotlin.collections.List<RuleDto>>

    /**
     * PATCH api/v1/setups/{id}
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
     * @param updateSetupDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [SetupDto]
     */
    @PATCH("api/v1/setups/{id}")
    suspend fun setupsUpdate(@Path("id") id: kotlin.String, @Body updateSetupDto: UpdateSetupDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<SetupDto>

    /**
     * PATCH api/v1/setups/{id}/rules/{ruleId}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param id 
     * @param ruleId 
     * @param updateRuleDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [RuleDto]
     */
    @PATCH("api/v1/setups/{id}/rules/{ruleId}")
    suspend fun setupsUpdateRule(@Path("id") id: kotlin.String, @Path("ruleId") ruleId: kotlin.String, @Body updateRuleDto: UpdateRuleDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<RuleDto>

    /**
     * DELETE api/v1/variants/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: main_variant: promote another first
     *
     * @param id 
     * @return [DeleteOutcomeDto]
     */
    @DELETE("api/v1/variants/{id}")
    suspend fun variantsDelete(@Path("id") id: kotlin.String): Response<DeleteOutcomeDto>

    /**
     * POST api/v1/variants/{id}/promote
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [VariantDto]
     */
    @POST("api/v1/variants/{id}/promote")
    suspend fun variantsPromote(@Path("id") id: kotlin.String): Response<VariantDto>

    /**
     * PATCH api/v1/variants/{id}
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
     * @param updateVariantDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [VariantDto]
     */
    @PATCH("api/v1/variants/{id}")
    suspend fun variantsUpdate(@Path("id") id: kotlin.String, @Body updateVariantDto: UpdateVariantDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<VariantDto>

}
