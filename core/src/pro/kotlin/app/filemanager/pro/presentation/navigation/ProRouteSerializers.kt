package app.filemanager.pro.presentation.navigation

import androidx.navigation3.runtime.NavKey
import androidx.savedstate.serialization.SavedStateConfiguration
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

val proNavKeySerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ProLoginRoute::class, ProLoginRoute.serializer())
        subclass(ProRegistrationRoute::class, ProRegistrationRoute.serializer())
        subclass(ProRecoveryRoute::class, ProRecoveryRoute.serializer())
        subclass(ProMarketplaceRoute::class, ProMarketplaceRoute.serializer())
        subclass(ProUserProfileRoute::class, ProUserProfileRoute.serializer())
        subclass(ProLoginDevicesRoute::class, ProLoginDevicesRoute.serializer())
        subclass(ProEditProfileRoute::class, ProEditProfileRoute.serializer())
        subclass(ProChangePasswordRoute::class, ProChangePasswordRoute.serializer())
        subclass(ProPersonalSettingsRoute::class, ProPersonalSettingsRoute.serializer())
        subclass(ProManualDataSyncRoute::class, ProManualDataSyncRoute.serializer())
    }
}

val proSavedStateConfiguration = SavedStateConfiguration {
    serializersModule = proNavKeySerializersModule
}
