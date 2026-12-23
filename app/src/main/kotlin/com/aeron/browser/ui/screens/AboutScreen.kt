package com.aeron.browser.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.aeron.browser.R
import com.aeron.browser.ui.Screen
import com.aeron.browser.BuildConfig
import com.aeron.browser.ui.performSafePop
import com.aeron.browser.ui.theme.AERONBackground
import com.aeron.browser.ui.theme.AERONRadius
import com.aeron.browser.ui.theme.AERONSpace
import com.aeron.browser.viewmodel.BrowserViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    nav: NavHostController,
    browserVm: BrowserViewModel,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about)) },
                navigationIcon = {
                    IconButton(onClick = { nav.performSafePop() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(
                painter = painterResource(
                    if (isSystemInDarkTheme()) R.drawable.logo_home else R.drawable.logo_home_light
                ),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.size(96.dp),
            )
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            Text(
                stringResource(R.string.about_body),
                style = MaterialTheme.typography.bodyMedium,
            )

            Text(stringResource(R.string.about_features_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.about_feature_adblock))
            Text(stringResource(R.string.about_feature_tabs))
            Text(stringResource(R.string.about_feature_theme))
            Text(stringResource(R.string.about_feature_privacy))

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            Text(stringResource(R.string.about_license), style = MaterialTheme.typography.bodyMedium)

            Button(onClick = { browserVm.navigate("https://github.com/HyuiOWO/AERON") }) {
                Text(stringResource(R.string.open_source))
            }
        }
    }
}
