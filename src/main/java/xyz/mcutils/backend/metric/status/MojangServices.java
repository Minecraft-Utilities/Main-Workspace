package xyz.mcutils.backend.metric.status;

import java.util.List;

public final class MojangServices {
    public static final List<MonitoredService> ALL = List.of(
            new MonitoredService("api", "Mojang API", "https://api.mojang.com/users/profiles/minecraft/Notch"),
            new MonitoredService("account", "Mojang Account", "https://account.mojang.com/"),
            new MonitoredService("session", "Session Server", "https://sessionserver.mojang.com/blockedservers"),
            new MonitoredService("minecraft-services", "Minecraft Services", "https://api.minecraftservices.com/minecraft/profile/lookup/name/Notch"),
            new MonitoredService("xbox-auth", "Xbox Authentication", "https://user.auth.xboxlive.com/"),
            new MonitoredService("xbox-live-auth", "Xbox Live Auth", "https://auth.xboxlive.com/"),
            new MonitoredService("xsts", "Xbox Secure Token Service", "https://xsts.auth.xboxlive.com/"),
            new MonitoredService("textures", "Textures", "https://textures.minecraft.net/"),
            new MonitoredService("piston-meta", "Version Metadata", "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"),
            new MonitoredService("launcher-meta", "Launcher Metadata", "https://launchermeta.mojang.com/mc/game/version_manifest.json"),
            new MonitoredService("piston-data", "Game Downloads", "https://piston-data.mojang.com/"),
            new MonitoredService("resources", "Game Assets", "https://resources.download.minecraft.net/"),
            new MonitoredService("libraries", "Game Libraries", "https://libraries.minecraft.net/"),
            new MonitoredService("launcher", "Launcher Downloads", "https://launcher.mojang.com/"),
            new MonitoredService("realms-java", "Realms (Java)", "https://pc.realms.minecraft.net/"),
            new MonitoredService("realms-bedrock", "Realms (Bedrock)", "https://pocket.realms.minecraft.net/"),
            new MonitoredService("marketplace", "Marketplace", "https://store.mktpl.minecraft-services.net/")
    );
}
