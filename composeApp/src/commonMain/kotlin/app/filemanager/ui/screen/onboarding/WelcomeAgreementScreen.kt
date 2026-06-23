package app.filemanager.ui.screen.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.utils.SettingsUtils

class WelcomeAgreementScreen(
    private val onAccepted: () -> Unit,
) : AppScreenRoute {
    @Composable
    override fun Content() {
        var agreementAccepted by rememberSaveable { mutableStateOf(false) }
        var selectedDocumentType by remember { mutableStateOf<WelcomeAgreementDocumentType?>(null) }

        AppScaffold { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                BoxWithConstraints(
                    modifier = Modifier.weight(1f)
                ) {
                    val contentLayout = resolveWelcomeAgreementContentLayout(
                        width = maxWidth,
                        height = maxHeight
                    )
                    WelcomeAgreementContent(
                        layout = contentLayout,
                        onDocumentRequested = { item -> selectedDocumentType = item },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                WelcomeAgreementBottomBar(
                    agreementAccepted = agreementAccepted,
                    onAgreementAcceptedChange = { item -> agreementAccepted = item },
                    onDocumentRequested = { item -> selectedDocumentType = item },
                    onContinue = {
                        if (canContinueWelcomeAgreement(agreementAccepted)) {
                            SettingsUtils.setWelcomeAgreementAccepted(true)
                            onAccepted()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        selectedDocumentType?.let { type ->
            WelcomeAgreementDocumentDialog(
                document = welcomeAgreementDocument(type),
                onDismiss = { selectedDocumentType = null }
            )
        }
    }
}

@Composable
private fun WelcomeAgreementContent(
    layout: WelcomeAgreementContentLayout,
    onDocumentRequested: (WelcomeAgreementDocumentType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val maxContentWidth = welcomeAgreementContentMaxWidth(layout)

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .then(
                if (shouldScrollWelcomeAgreementContent()) {
                    Modifier.verticalScroll(scrollState)
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        if (layout == WelcomeAgreementContentLayout.Row) {
            Row(
                modifier = Modifier
                    .widthIn(max = maxContentWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp, vertical = 36.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                WelcomeAgreementHero(
                    modifier = Modifier.weight(0.9f)
                )
                WelcomeAgreementDetails(
                    onDocumentRequested = onDocumentRequested,
                    modifier = Modifier.weight(1.1f)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .widthIn(max = maxContentWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                WelcomeAgreementHero()
                WelcomeAgreementDetails(
                    onDocumentRequested = onDocumentRequested,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun WelcomeAgreementHero(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Text(
                        text = "FM",
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = welcomeAgreementTitle(),
                    style = MaterialTheme.typography.displaySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = welcomeAgreementSubtitle(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                )
            }
        }
        WelcomeAgreementPolicySummary()
    }
}

@Composable
private fun WelcomeAgreementPolicySummary(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "开始前请确认",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        listOf(
            "文件访问权限只用于你发起的浏览、管理和传输操作。",
            "局域网发现和设备连接只在软件功能需要时使用。",
            "应用默认不会主动上传本地文件。"
        ).forEach { item ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp).padding(top = 2.dp)
                )
                Text(
                    text = item,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun WelcomeAgreementDetails(
    onDocumentRequested: (WelcomeAgreementDocumentType) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        welcomeAgreementFeatures.forEach { feature ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 1.dp
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = feature.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = feature.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = feature.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        TextButton(
            onClick = { onDocumentRequested(WelcomeAgreementDocumentType.PrivacyPolicy) },
            contentPadding = PaddingValues(horizontal = 0.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text("查看隐私政策如何覆盖这些功能")
        }
    }
}

@Composable
private fun WelcomeAgreementBottomBar(
    agreementAccepted: Boolean,
    onAgreementAcceptedChange: (Boolean) -> Unit,
    onDocumentRequested: (WelcomeAgreementDocumentType) -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        tonalElevation = 3.dp,
        color = MaterialTheme.colorScheme.surface
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val useRow = maxWidth > 640.dp
            if (useRow) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 1120.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AgreementConsent(
                        agreementAccepted = agreementAccepted,
                        onAgreementAcceptedChange = onAgreementAcceptedChange,
                        onDocumentRequested = onDocumentRequested,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = onContinue,
                        enabled = canContinueWelcomeAgreement(agreementAccepted)
                    ) {
                        Text("同意并继续")
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AgreementConsent(
                        agreementAccepted = agreementAccepted,
                        onAgreementAcceptedChange = onAgreementAcceptedChange,
                        onDocumentRequested = onDocumentRequested,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = onContinue,
                        enabled = canContinueWelcomeAgreement(agreementAccepted),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("同意并继续")
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AgreementConsent(
    agreementAccepted: Boolean,
    onAgreementAcceptedChange: (Boolean) -> Unit,
    onDocumentRequested: (WelcomeAgreementDocumentType) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onAgreementAcceptedChange(!agreementAccepted) }
            .padding(end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = agreementAccepted,
            onCheckedChange = onAgreementAcceptedChange
        )
        Column {
            Text(
                text = "我已阅读并同意",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { onDocumentRequested(WelcomeAgreementDocumentType.UserAgreement) },
                    contentPadding = PaddingValues(horizontal = 0.dp)
                ) {
                    Text("用户协议")
                }
                Text(
                    text = "和",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = { onDocumentRequested(WelcomeAgreementDocumentType.PrivacyPolicy) },
                    contentPadding = PaddingValues(horizontal = 0.dp)
                ) {
                    Text("隐私政策")
                }
            }
        }
    }
}

@Composable
private fun WelcomeAgreementDocumentDialog(
    document: WelcomeAgreementDocument,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(document.title) },
        text = {
            Column(
                modifier = Modifier
                    .height(320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                document.paragraphs.forEachIndexed { index, paragraph ->
                    Text(
                        text = "${index + 1}. $paragraph",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("知道了")
            }
        }
    )
}
