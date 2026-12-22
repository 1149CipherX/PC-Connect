using System.IO;
using System.Text.Json;
using Microsoft.Win32;

namespace PcConnect.WindowsHost.Services;

public sealed class HostUiSettings
{
    public HostThemeMode ThemeMode { get; set; } = HostThemeMode.FollowSystem;
    public HostThemeStyle ThemeStyle { get; set; } = HostThemeStyle.NeonTech;
    public bool NotificationsEnabled { get; set; } = true;
    public bool ConfirmOnLeave { get; set; } = true;
    public bool MinimizeToTrayOnClose { get; set; } = false;
    public string UpdateRepo { get; set; } = "1149CipherX/PC-Connect";
}

/// <summary>
/// Persists Windows Host appearance, Follow-System theme mode, Leave/Stay guard, and updater settings.
/// </summary>
public sealed class WindowsSettingsStore
{
    private readonly string _settingsPath;

    public WindowsSettingsStore()
    {
        var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "PcConnect");
        Directory.CreateDirectory(dir);
        _settingsPath = Path.Combine(dir, "host_settings.json");
    }

    public HostUiSettings Load()
    {
        try
        {
            if (File.Exists(_settingsPath))
            {
                var loaded = JsonSerializer.Deserialize<HostUiSettings>(File.ReadAllText(_settingsPath));
                if (loaded is not null)
                {
                    if (string.IsNullOrWhiteSpace(loaded.UpdateRepo))
                    {
                        loaded.UpdateRepo = "1149CipherX/PC-Connect";
                    }
                    return loaded;
                }
            }
        }
        catch
        {
        }
        return new HostUiSettings();
    }

    public void Save(HostUiSettings settings)
    {
        try
        {
            File.WriteAllText(
                _settingsPath,
                JsonSerializer.Serialize(settings, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch
        {
        }
    }

    /// <summary>Reads Windows 10/11 "AppsUseLightTheme" personalization setting cleanly.</summary>
    public static bool IsWindowsSystemDark()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
            var val = key?.GetValue("AppsUseLightTheme");
            if (val is int intVal)
            {
                return intVal == 0;
            }
        }
        catch
        {
        }
        return false;
    }
}
