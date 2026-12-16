package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.AccountConflictDto
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.AccountPageDto
import com.wisdomose.journalbuddy.api.models.CreateAccountDto
import com.wisdomose.journalbuddy.api.models.CreateTransactionDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.TransactionConflictDto
import com.wisdomose.journalbuddy.api.models.TransactionDto
import com.wisdomose.journalbuddy.api.models.TransactionPageDto
import com.wisdomose.journalbuddy.api.models.UpdateAccountDto

interface AccountsApi {
    /**
     * POST api/v1/accounts/{id}/transactions
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @param createTransactionDto 
     * @return [TransactionDto]
     */
    @POST("api/v1/accounts/{id}/transactions")
    suspend fun accountsAddTransaction(@Path("id") id: kotlin.String, @Body createTransactionDto: CreateTransactionDto): Response<TransactionDto>

    /**
     * POST api/v1/accounts
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param createAccountDto 
     * @return [AccountDto]
     */
    @POST("api/v1/accounts")
    suspend fun accountsCreate(@Body createAccountDto: CreateAccountDto): Response<AccountDto>

    /**
     * GET api/v1/accounts/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [AccountDto]
     */
    @GET("api/v1/accounts/{id}")
    suspend fun accountsGet(@Path("id") id: kotlin.String): Response<AccountDto>

    /**
     * GET api/v1/accounts
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *
     * @param limit  (optional, default to 50L)
     * @param cursor nextCursor from the previous page (optional)
     * @return [AccountPageDto]
     */
    @GET("api/v1/accounts")
    suspend fun accountsList(@Query("limit") limit: kotlin.Long? = 50L, @Query("cursor") cursor: kotlin.String? = null): Response<AccountPageDto>

    /**
     * DELETE api/v1/accounts/{id}/transactions/{transactionId}
     * 
     * 
     * Responses:
     *  - 204: Removed
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param id 
     * @param transactionId 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [Unit]
     */
    @DELETE("api/v1/accounts/{id}/transactions/{transactionId}")
    suspend fun accountsRemoveTransaction(@Path("id") id: kotlin.String, @Path("transactionId") transactionId: kotlin.String, @Header("If-Match") ifMatch: kotlin.String? = null): Response<Unit>

    /**
     * GET api/v1/accounts/{id}/transactions
     * 
     * 
     * Responses:
     *  - 200: Newest first
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @param limit  (optional, default to 50L)
     * @param cursor nextCursor from the previous page (optional)
     * @return [TransactionPageDto]
     */
    @GET("api/v1/accounts/{id}/transactions")
    suspend fun accountsTransactions(@Path("id") id: kotlin.String, @Query("limit") limit: kotlin.Long? = 50L, @Query("cursor") cursor: kotlin.String? = null): Response<TransactionPageDto>

    /**
     * PATCH api/v1/accounts/{id}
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
     * @param updateAccountDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [AccountDto]
     */
    @PATCH("api/v1/accounts/{id}")
    suspend fun accountsUpdate(@Path("id") id: kotlin.String, @Body updateAccountDto: UpdateAccountDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<AccountDto>

}
