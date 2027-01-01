package io.github.adkimsm.cirno.ui.style.material.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.configs.checkers.AppConfigs
import io.github.adkimsm.cirno.ui.core.feature.AppConfigOomAdjDialogHost
import io.github.adkimsm.cirno.ui.core.feature.AppConfigTarget
import io.github.adkimsm.cirno.ui.core.feature.backgroundOomAdjItems
import io.github.adkimsm.cirno.ui.core.feature.backgroundOomAdjSelectedIndex
import io.github.adkimsm.cirno.ui.core.feature.formatScheduledThawInterval
import io.github.adkimsm.cirno.ui.core.feature.rememberAppConfigState
import io.github.adkimsm.cirno.ui.core.utils.shouldShowSplitPane
import io.github.adkimsm.cirno.ui.style.material.component.MaterialDropdownItem
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPageScaffold
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPillSearchBar
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSectionHeader
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSegmentedScope
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSliderItem
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSettingsSection
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSurfaceCard
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSwitchItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaterialApplicationHome(
    target: AppConfigTarget,
    onBack: () -> Unit,
) {
    val isWideScreen = shouldShowSplitPane()
    val holder = rememberAppConfigState(target)
    val whiteAppSummary = stringResource(R.string.white_app_summary)
    val blackAppSummary = stringResource(R.string.black_app_summary)
    val whitelistExemptionBlocked = stringResource(R.string.whitelist_exemption_blocked)
    var processQuery by rememberSaveable { mutableStateOf("") }
    val processBehaviors = stringArrayResource(R.array.process_behaviors)
    val backgroundOomAdjUpdateFailed = stringResource(R.string.background_oom_level_update_failed)
    val batteryOptimizationUpdateFailedText = stringResource(R.string.battery_optimization_update_failed)

    val appInfoTitle = stringResource(R.string.app_info)
    val whiteAppTitle = stringResource(R.string.white_app)
    val batteryOptTitle = stringResource(R.string.battery_opt)
    val batteryOptSharedSummary = stringResource(R.string.battery_optimization_shared_state)
    val backgroundPlayTitle = stringResource(R.string.background_play)
    val locationCheckTitle = stringResource(R.string.location_check)
    val bluetoothCheckTitle = stringResource(R.string.bluetooth_check)
    val ignoreBinderTitle = stringResource(R.string.ignore_binder)
    val ignoreAmsBinderTitle = stringResource(R.string.ignore_ams_binder)
    val respondAmsBinderTitle = stringResource(R.string.respond_ams_binder)
    val amsBinderRespondSummary = stringResource(R.string.ams_binder_app_respond_summary)
    val amsBinderIgnoreSummary = stringResource(R.string.ams_binder_app_ignore_summary)
    val netReceiveTitle = stringResource(R.string.netreceive_unfreeze)
    val packetRequiredSummary = stringResource(R.string.packet_required_summary)
    val networkSpeedCheckTitle = stringResource(R.string.network_speed_check)
    val ongoingNotificationTitle = stringResource(R.string.ongoing_notification)
    val ongoingNotificationError = stringResource(R.string.ongoing_notification_update_failed)
    val blockAutostartTitle = stringResource(R.string.block_autostart)
    val backgroundOomTitle = stringResource(R.string.background_oom_level)
    val pushWakeFreezeDelayAppTitle = stringResource(R.string.push_wake_freeze_delay_app)
    val pushWakeFreezeDelayFollowGlobal = stringResource(R.string.push_wake_freeze_delay_follow_global)
    val pushWakeFreezeDelayUpdateFailed = stringResource(R.string.push_wake_freeze_delay_update_failed)
    val scheduledThawTitle = stringResource(R.string.scheduled_thaw)
    val scheduledThawIntervalTitle = stringResource(R.string.scheduled_thaw_interval)
    val scheduledThawDurationTitle = stringResource(R.string.scheduled_thaw_duration)
    val scheduledThawUpdateFailed = stringResource(R.string.scheduled_thaw_update_failed)
    val backgroundOomOptions = backgroundOomAdjItems(holder.backgroundOomAdj)
    val blackAppTitle = stringResource(R.string.black_app)

    val processFreezeControlTitle = stringResource(R.string.process_freeze_control)
    val noProcessHint = stringResource(R.string.no_process_hint)

    AppConfigOomAdjDialogHost(holder)

    MaterialPageScaffold(
        title = target.appName,
        subtitle = target.packageName + if (target.userId != 0) "#${target.userId}" else "",
        padding = PaddingValues(bottom = if (isWideScreen) 0.dp else 16.dp),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                )
            }
        },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "app_config") {
            MaterialSettingsSection(title = appInfoTitle) {
                if (holder.isSystemApp == true) MaterialSwitchItem(
                    icon = Icons.Rounded.Block,
                    title = blackAppTitle,
                    summary = blackAppSummary,
                    checked = holder.black,
                ) {
                    holder.onBlackChanged(it)
                }

                if (holder.isSystemApp == false) {
                    MaterialSwitchItem(
                        icon = Icons.Rounded.VerifiedUser,
                        title = whiteAppTitle,
                        summary = whiteAppSummary,
                        checked = holder.white,
                        enabled = !holder.whitelistOrOngoingNotificationUpdating,
                    ) {
                        holder.onWhiteChanged(it)
                    }
                }

                if (holder.isSystemApp == false && holder.batteryOptimizationTakeoverEnabled) {
                    MaterialSwitchItem(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = batteryOptTitle,
                        summary = if (holder.batteryOptimizationDiffers) batteryOptSharedSummary else null,
                        checked = holder.batteryOptimizationEnabled,
                        enabled = !holder.batteryOptimizationUnknown && !holder.batteryOptimizationUpdating,
                    ) {
                        holder.onBatteryOptimizationChanged(it, batteryOptimizationUpdateFailedText)
                    }
                }

                if (holder.showFreezeOptions) {
                    if (holder.showExemptions) {
                        MaterialSwitchItem(
                            icon = Icons.Rounded.MusicNote,
                            title = backgroundPlayTitle,
                            summary = null,
                            checked = holder.backgroundPlay,
                            enabled = !holder.userWhitelist,
                        ) {
                            holder.onBackgroundPlayChanged(it, whitelistExemptionBlocked)
                        }
                        MaterialSwitchItem(
                            icon = Icons.Rounded.LocationOn,
                            title = locationCheckTitle,
                            summary = null,
                            checked = holder.locationUse,
                            enabled = !holder.userWhitelist,
                        ) {
                            holder.onLocationUseChanged(it, whitelistExemptionBlocked)
                        }
                        MaterialSwitchItem(
                            icon = Icons.Rounded.Bluetooth,
                            title = bluetoothCheckTitle,
                            summary = null,
                            checked = holder.bluetoothUse,
                            enabled = !holder.userWhitelist,
                        ) {
                            holder.onBluetoothUseChanged(it, whitelistExemptionBlocked)
                        }
                        MaterialSwitchItem(
                            icon = Icons.Rounded.Block,
                            title = ignoreBinderTitle,
                            summary = null,
                            checked = holder.ignoreBinder,
                            enabled = true,
                        ) {
                            holder.onIgnoreBinderChanged(it)
                        }
                        MaterialSwitchItem(
                            icon = Icons.Rounded.Block,
                            title = if (holder.globalIgnoreAmsBinder) respondAmsBinderTitle
                                else ignoreAmsBinderTitle,
                            summary = if (holder.globalIgnoreAmsBinder) amsBinderRespondSummary
                                else amsBinderIgnoreSummary,
                            checked = holder.amsBinderOverride,
                            enabled = true,
                        ) {
                            holder.onAmsBinderOverrideChanged(it)
                        }
                        MaterialSwitchItem(
                            icon = Icons.Rounded.WifiTethering,
                            title = netReceiveTitle,
                            summary = if (holder.packetAvailable == true) null else packetRequiredSummary,
                            checked = holder.networkMessage,
                            enabled = holder.packetAvailable == true && !holder.userWhitelist,
                        ) {
                            holder.onNetworkMessageChanged(it, whitelistExemptionBlocked)
                        }
                        MaterialSwitchItem(
                            icon = Icons.Rounded.NetworkCheck,
                            title = networkSpeedCheckTitle,
                            summary = null,
                            checked = holder.networkSpeed,
                            enabled = !holder.userWhitelist,
                        ) {
                            holder.onNetworkSpeedChanged(it, whitelistExemptionBlocked)
                        }
                        MaterialSwitchItem(
                            icon = Icons.Rounded.NotificationsActive,
                            title = ongoingNotificationTitle,
                            summary = null,
                            checked = holder.ongoingNotification,
                            enabled = !holder.userWhitelist && !holder.whitelistOrOngoingNotificationUpdating,
                        ) {
                            holder.onOngoingNotificationChanged(it, ongoingNotificationError)
                        }
                    }

                    MaterialSwitchItem(
                        icon = Icons.Rounded.DoNotDisturbOn,
                        title = blockAutostartTitle,
                        summary = null,
                        checked = holder.blockAutostart,
                        enabled = !holder.userWhitelist,
                    ) {
                        holder.onBlockAutostartChanged(it, whitelistExemptionBlocked)
                    }

                    MaterialDropdownItem(
                        icon = Icons.Rounded.Layers,
                        title = backgroundOomTitle,
                        items = backgroundOomOptions,
                        selectedIndex = backgroundOomAdjSelectedIndex(holder.backgroundOomAdj),
                    ) { index ->
                        holder.onBackgroundOomAdjPresetSelected(index, backgroundOomAdjUpdateFailed)
                    }

                    MaterialSliderItem(
                        icon = Icons.Rounded.Alarm,
                        title = pushWakeFreezeDelayAppTitle,
                        valueText = if (holder.pushWakeFreezeDelay.toInt() <= 0) {
                            "$pushWakeFreezeDelayFollowGlobal (${holder.globalPushWakeFreezeDelay} s)"
                        } else {
                            "${holder.pushWakeFreezeDelay.toInt()} s"
                        },
                        value = holder.pushWakeFreezeDelay,
                        valueRange = 0f..120f,
                        steps = 119,
                        onValueChange = { holder.pushWakeFreezeDelay = it },
                        onValueFinished = { holder.commitPushWakeFreezeDelay(pushWakeFreezeDelayUpdateFailed) },
                    )

                    MaterialSwitchItem(
                        icon = Icons.Rounded.Alarm,
                        title = scheduledThawTitle,
                        summary = if (holder.scheduledThawEnabled) {
                            formatScheduledThawInterval(holder.scheduledThawIntervalMinutes.toInt())
                        } else null,
                        checked = holder.scheduledThawEnabled,
                    ) {
                        holder.onScheduledThawEnabledChanged(it, scheduledThawUpdateFailed)
                    }

                    if (holder.scheduledThawEnabled) {
                        MaterialSliderItem(
                            icon = Icons.Rounded.Alarm,
                            title = scheduledThawIntervalTitle,
                            valueText = formatScheduledThawInterval(holder.scheduledThawIntervalMinutes.toInt()),
                            value = holder.scheduledThawIntervalMinutes,
                            valueRange = 1f..1440f,
                            steps = 0,
                            onValueChange = { holder.scheduledThawIntervalMinutes = it },
                            onValueFinished = { holder.commitScheduledThaw(scheduledThawUpdateFailed) },
                        )
                        MaterialSliderItem(
                            icon = Icons.Rounded.Alarm,
                            title = scheduledThawDurationTitle,
                            valueText = "${holder.scheduledThawDurationSeconds.toInt()} s",
                            value = holder.scheduledThawDurationSeconds,
                            valueRange = 5f..300f,
                            steps = 0,
                            onValueChange = { holder.scheduledThawDurationSeconds = it },
                            onValueFinished = { holder.commitScheduledThaw(scheduledThawUpdateFailed) },
                        )
                    }
                }
            }
        }

        if (holder.showProcessControl) {
            item(key = "process_control") {
                Column(modifier = Modifier.animateItem()) {
                    MaterialSectionHeader(title = processFreezeControlTitle)
                    if (holder.processList.isEmpty()) {
                        MaterialSurfaceCard(contentPadding = PaddingValues(20.dp)) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = noProcessHint,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        MaterialPillSearchBar(
                            query = processQuery,
                            onQueryChange = { processQuery = it },
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        val query = processQuery.trim()
                        val visibleProcesses = if (query.isEmpty()) {
                            holder.processList
                        } else {
                            holder.processList.filter { it.contains(query, ignoreCase = true) }
                        }

                        if (visibleProcesses.isEmpty()) {
                            MaterialSurfaceCard(contentPadding = PaddingValues(20.dp)) {
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = noProcessHint,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            val behaviors = remember(processBehaviors) { processBehaviors.toList() }
                            MaterialSettingsSection {
                                visibleProcesses.forEach { processName ->
                                    item { index, count ->
                                        val behavior = remember(processName) {
                                            mutableStateOf(
                                                AppConfigs.getProcessBehavior(
                                                    target.packageName,
                                                    target.userId,
                                                    processName,
                                                )
                                            )
                                        }
                                        ProcessBehaviorDropdownRow(
                                            processName = processName,
                                            behaviors = behaviors,
                                            selectedIndex = behavior.value,
                                            index = index,
                                            count = count,
                                            onSelect = { selected ->
                                                holder.setProcessBehavior(processName, selected, behavior)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessBehaviorDropdownRow(
    processName: String,
    behaviors: List<String>,
    selectedIndex: Int,
    index: Int,
    count: Int,
    onSelect: (Int) -> Unit,
) {
    val scope = remember(processName, behaviors, selectedIndex) {
        MaterialSegmentedScope().apply {
            MaterialDropdownItem(
                icon = Icons.Rounded.Memory,
                title = processName,
                items = behaviors,
                selectedIndex = selectedIndex,
                onSelectedIndexChange = onSelect,
            )
        }
    }
    scope.items.firstOrNull()?.invoke(index, count)
}
