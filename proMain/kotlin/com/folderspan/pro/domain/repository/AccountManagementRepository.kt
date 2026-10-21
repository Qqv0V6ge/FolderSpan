package com.folderspan.pro.domain.repository

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.domain.model.*

interface AccountManagementRepository {
    suspend fun load(section: AccountManagementSection, page: Int, token: String): ApiResult<AccountManagementData>
    suspend fun unpublish(publication: AccountPublication, token: String): ApiResult<Unit>
}
