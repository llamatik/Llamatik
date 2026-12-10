package com.llamatik.sdk.agent.capability

/** Calendar and reminders open an .ics file in the system calendar app; the user confirms the import there. */
class DesktopCapabilityProvider : PlatformCapabilityProvider {
    override fun discoverCapabilities(): Set<Capability> = setOf(
        Capability(KnownCapabilities.CLIPBOARD, "Clipboard", true),
        Capability(KnownCapabilities.BROWSER, "Browser", true),
        Capability(KnownCapabilities.OPEN_URL, "Open URL", true),
        Capability(KnownCapabilities.NOTIFICATIONS, "Notifications", false),
        Capability(KnownCapabilities.STORAGE, "Storage", true),
        Capability(KnownCapabilities.NETWORK, "Network", true),
        Capability(KnownCapabilities.CALENDAR, "Calendar", true),
        Capability(KnownCapabilities.REMINDERS, "Reminders", true),
        Capability(KnownCapabilities.CONTACTS, "Contacts", false),
        Capability(KnownCapabilities.SHARE, "Share", false),
        Capability(KnownCapabilities.OPEN_APPS, "Open Apps", false),
        Capability(KnownCapabilities.CAMERA, "Camera", false),
        Capability(KnownCapabilities.PHOTOS, "Photos", false),
        Capability(KnownCapabilities.LOCATION, "Location", false),
        Capability(KnownCapabilities.TORCH, "Torch", false),
        Capability(KnownCapabilities.WIFI, "WiFi", false),
        Capability(KnownCapabilities.BLUETOOTH, "Bluetooth", false),
        Capability(KnownCapabilities.MAPS, "Maps", false),
        Capability(KnownCapabilities.ACCESSIBILITY, "Accessibility", false),
    )
}
