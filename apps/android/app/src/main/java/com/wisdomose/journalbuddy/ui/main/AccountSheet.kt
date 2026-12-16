package com.wisdomose.journalbuddy.ui.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.OptionRow
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.theme.JbColors

/** `Sheet — Account`: the accounts with their equity, the chosen one checked, and Manage accounts. */
@Composable
fun AccountSheet(
    accounts: List<AccountDto>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
    onManage: (() -> Unit)? = null,
    allowAll: Boolean = false,
) {
    JbSheet(stringResource(R.string.account_sheet_title), onDismiss) {
        Column {
            if (allowAll) {
                OptionRow(stringResource(R.string.all_accounts), selected = selectedId == null, onClick = { onSelect(null) }, first = true)
            }
            accounts.filter { !it.archived }.forEachIndexed { i, a ->
                OptionRow(
                    title = a.name,
                    selected = a.id == selectedId,
                    onClick = { onSelect(a.id) },
                    first = i == 0 && !allowAll,
                    sub = listOfNotNull(a.platform, a.accountCurrency).joinToString(" · "),
                    value = Format.money(a.equity, a.accountCurrency, 0),
                    leading = { LucideIcon(JbIcons.wallet, JbColors.text, 18.dp) },
                )
            }
        }
        if (onManage != null) {
            Column {
                Divider()
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onManage).padding(horizontal = 4.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LucideIcon(JbIcons.settings2, JbColors.text, 17.dp)
                    Text(stringResource(R.string.manage_accounts), style = text(14, FontWeight.Medium))
                }
            }
        }
    }
}
