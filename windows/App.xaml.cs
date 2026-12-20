using System.Windows;
using System.Windows.Media;

namespace PcConnect.WindowsHost;

public partial class App : Application
{
    public void ApplyTheme(bool isDark)
    {
        if (isDark)
        {
            SetBrush("PageBackground", "#09111F");
            SetBrush("HeaderBackground", "#0E1728");
            SetBrush("HeaderBorder", "#223654");
            SetBrush("CardBackground", "#111C2E");
            SetBrush("SurfaceAlt", "#16253C");
            SetBrush("SurfaceAltBorder", "#223654");
            SetBrush("Ink", "#EAF3FF");
            SetBrush("MutedInk", "#93A8C6");
            SetBrush("Accent", "#18C8FF");
            SetBrush("Border", "#223654");
            SetBrush("BadgeBg", "#172B47");
            SetBrush("BadgeInk", "#4AD8FF");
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
            SetBrush("LogoContainerBg", "#0E1A2D");
            SetBrush("HeaderPillBg", "#172B47");
            SetBrush("HeaderPillInk", "#EAF3FF");
            SetBrush("HeaderPillDot", "#F2B95F");
            SetBrush("FooterBackground", "#0E1728");
        }
        else
        {
            SetBrush("PageBackground", "#F3F7FC");
            SetBrush("HeaderBackground", "#FFFFFF");
            SetBrush("HeaderBorder", "#D6E1EE");
            SetBrush("CardBackground", "#FFFFFF");
            SetBrush("SurfaceAlt", "#F7F9FC");
            SetBrush("SurfaceAltBorder", "#E3E9F1");
            SetBrush("Ink", "#0F1B2D");
            SetBrush("MutedInk", "#54647B");
            SetBrush("Accent", "#1459C6");
            SetBrush("Border", "#D6E1EE");
            SetBrush("BadgeBg", "#E7EFF9");
            SetBrush("BadgeInk", "#1459C6");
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
            SetBrush("LogoContainerBg", "#EAF2FC");
            SetBrush("HeaderPillBg", "#E7EFF9");
            SetBrush("HeaderPillInk", "#0F1B2D");
            SetBrush("HeaderPillDot", "#D9822B");
            SetBrush("FooterBackground", "#FFFFFF");
        }
    }

    private void SetBrush(string key, string hex)
    {
        var color = (Color)ColorConverter.ConvertFromString(hex);
        var brush = new SolidColorBrush(color);
        brush.Freeze();
        Resources[key] = brush;
    }
}
