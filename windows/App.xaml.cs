using System.Windows;
using System.Windows.Media;

namespace PcConnect.WindowsHost;

public enum HostThemeMode
{
    FollowSystem,
    Light,
    Dark,
}

public enum HostThemeStyle
{
    NeonTech,
    Emerald,
    Sunset,
    Violet,
    Amber,
    Crimson,
    Graphite,
}

public partial class App : System.Windows.Application
{
    public void ApplyTheme(HostThemeStyle style, bool isDark)
    {
        var palette = GetPalette(style, isDark);

        SetBrush("PageBackground", palette.PageBg);
        SetBrush("HeaderBackground", palette.Surface);
        SetBrush("HeaderBorder", palette.Border);
        SetBrush("CardBackground", palette.Surface);
        SetBrush("SurfaceAlt", palette.SurfaceAlt);
        SetBrush("SurfaceAltBorder", palette.Border);
        SetBrush("Ink", palette.Ink);
        SetBrush("MutedInk", palette.Muted);
        SetBrush("Accent", palette.Accent);
        SetBrush("Border", palette.Border);
        SetBrush("BadgeBg", palette.BadgeBg);
        SetBrush("BadgeInk", palette.BadgeInk);
        SetBrush("LogoContainerBg", palette.SurfaceAlt);
        SetBrush("HeaderPillBg", palette.BadgeBg);
        SetBrush("HeaderPillInk", palette.Ink);
        SetBrush("FooterBackground", palette.Surface);

        if (isDark)
        {
            SetBrush("StatusCardBg", "#2B181E");
            SetBrush("StatusCardBorder", "#5C2B35");
            SetBrush("StatusCardTitle", "#FF8C82");
            SetBrush("StatusCardDetail", "#D7B2B5");
            SetBrush("StatusDot", "#FF6B6B");
            SetBrush("OnlineCardBg", "#0F2924");
            SetBrush("OnlineCardBorder", "#1E594B");
            SetBrush("OnlineCardTitle", "#4CE3A8");
            SetBrush("OnlineDot", "#2AE89E");
            SetBrush("WarningInk", "#F2B95F");
            SetBrush("DisabledButtonBg", "#1B2A42");
            SetBrush("DisabledButtonInk", "#6B809F");
            SetBrush("HeaderPillDot", "#F2B95F");
        }
        else
        {
            SetBrush("StatusCardBg", "#FFF6F3");
            SetBrush("StatusCardBorder", "#F5D7D0");
            SetBrush("StatusCardTitle", "#9D3E35");
            SetBrush("StatusCardDetail", "#79544F");
            SetBrush("StatusDot", "#D95C4F");
            SetBrush("OnlineCardBg", "#EEFBF6");
            SetBrush("OnlineCardBorder", "#BBE7D4");
            SetBrush("OnlineCardTitle", "#136F48");
            SetBrush("OnlineDot", "#16A368");
            SetBrush("WarningInk", "#8B5B16");
            SetBrush("DisabledButtonBg", "#E7ECF3");
            SetBrush("DisabledButtonInk", "#93A0B1");
            SetBrush("HeaderPillDot", "#D9822B");
        }
    }

    public static string GetThemeDisplayName(HostThemeStyle style) => style switch
    {
        HostThemeStyle.NeonTech => "Neon Tech",
        HostThemeStyle.Emerald => "Emerald",
        HostThemeStyle.Sunset => "Sunset",
        HostThemeStyle.Violet => "Violet",
        HostThemeStyle.Amber => "Amber",
        HostThemeStyle.Crimson => "Crimson",
        HostThemeStyle.Graphite => "Graphite",
        _ => "Neon Tech",
    };

    private static (string PageBg, string Surface, string SurfaceAlt, string Ink, string Muted, string Accent, string Border, string BadgeBg, string BadgeInk)
        GetPalette(HostThemeStyle style, bool isDark) => (style, isDark) switch
    {
        (HostThemeStyle.NeonTech, false) => ("#F3F7FC", "#FFFFFF", "#E9F1FB", "#0F1B2D", "#54647B", "#1459C6", "#D6E1EE", "#E7EFF9", "#1459C6"),
        (HostThemeStyle.NeonTech, true) => ("#09111F", "#111C2E", "#16253C", "#EAF3FF", "#93A8C6", "#18C8FF", "#223654", "#172B47", "#4AD8FF"),

        (HostThemeStyle.Emerald, false) => ("#F2FBF7", "#FFFFFF", "#E6F6EE", "#0D241C", "#4E6B60", "#0D7A56", "#C8E3D7", "#E2F5EC", "#0D7A56"),
        (HostThemeStyle.Emerald, true) => ("#071510", "#0E211A", "#153026", "#E7FBF3", "#8AB5A4", "#26DF9D", "#204437", "#15362A", "#4BEBB2"),

        (HostThemeStyle.Sunset, false) => ("#FFF7F4", "#FFFFFF", "#FFECE4", "#291612", "#77564D", "#D9532F", "#F0D4C9", "#FFEAE2", "#C84623"),
        (HostThemeStyle.Sunset, true) => ("#180D0B", "#241411", "#331D19", "#FFEFEA", "#C59B90", "#FF7A52", "#4B2B25", "#3C201A", "#FF9878"),

        (HostThemeStyle.Violet, false) => ("#F7F4FE", "#FFFFFF", "#EEE8FC", "#1B1433", "#615880", "#633CEB", "#DAD0F4", "#ECE4FD", "#5C35E2"),
        (HostThemeStyle.Violet, true) => ("#100B1D", "#19122D", "#251B42", "#F2EEFF", "#A89CC8", "#A78BFA", "#342859", "#291F4A", "#C4B0FF"),

        (HostThemeStyle.Amber, false) => ("#FCF9F1", "#FFFFFF", "#F8F0DC", "#241D11", "#6E624D", "#B86E00", "#E7D9B8", "#FAF0D7", "#A66300"),
        (HostThemeStyle.Amber, true) => ("#14110A", "#1F1A10", "#2C2516", "#FFF8E8", "#C2B28F", "#FFBE3D", "#453922", "#332A16", "#FFD06E"),

        (HostThemeStyle.Crimson, false) => ("#FFF4F6", "#FFFFFF", "#FDE8EC", "#2B1018", "#75525D", "#C81E4A", "#F0CBD5", "#FCE6EC", "#C01D47"),
        (HostThemeStyle.Crimson, true) => ("#180A0F", "#241017", "#331721", "#FFECF1", "#C398A5", "#FF5C87", "#4B2230", "#3A1925", "#FF88A8"),

        (HostThemeStyle.Graphite, false) => ("#F5F6F8", "#FFFFFF", "#ECEEF2", "#14181F", "#5D6675", "#20252E", "#D5DAE2", "#EAECEF", "#20252E"),
        (HostThemeStyle.Graphite, true) => ("#0D0E12", "#16181E", "#21242D", "#F3F5F8", "#949CA9", "#E4E8F0", "#2D313D", "#242832", "#E4E8F0"),

        _ => ("#F3F7FC", "#FFFFFF", "#E9F1FB", "#0F1B2D", "#54647B", "#1459C6", "#D6E1EE", "#E7EFF9", "#1459C6"),
    };

    private void SetBrush(string key, string hex)
    {
        var color = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(hex);
        var brush = new SolidColorBrush(color);
        brush.Freeze();
        Resources[key] = brush;
    }
}
