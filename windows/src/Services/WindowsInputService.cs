using System.Runtime.InteropServices;
using PcConnect.WindowsHost.Protocol;

namespace PcConnect.WindowsHost.Services;

/// <summary>
/// Synthesizes mouse and keyboard input via Win32 SendInput only while an authorized session permits input.
/// </summary>
public sealed class WindowsInputService : IInputControlService
{
    private const uint InputMouse = 0;
    private const uint InputKeyboard = 1;

    private const uint MouseEventMove = 0x0001;
    private const uint MouseEventLeftDown = 0x0002;
    private const uint MouseEventLeftUp = 0x0004;
    private const uint MouseEventRightDown = 0x0008;
    private const uint MouseEventRightUp = 0x0010;
    private const uint MouseEventMiddleDown = 0x0020;
    private const uint MouseEventMiddleUp = 0x0040;
    private const uint MouseEventWheel = 0x0800;
    private const uint MouseEventAbsolute = 0x8000;

    private const uint KeyEventExtendedKey = 0x0001;
    private const uint KeyEventKeyUp = 0x0002;
    private const uint KeyEventUnicode = 0x0004;

    private const ushort VkShift = 0x10;
    private const ushort VkControl = 0x11;
    private const ushort VkMenu = 0x12; // Alt
    private const ushort VkLWin = 0x5B;

    private const int HorzRes = 8;
    private const int VertRes = 10;
    private const int DesktopVertRes = 117;
    private const int DesktopHorzRes = 118;

    public Task<CapabilityStatus> GetStatusAsync(CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();
        return Task.FromResult(new CapabilityStatus(true, "Ready (Win32 SetCursorPos + SendInput)"));
    }

    public void HandleMouse(ControlEnvelope envelope)
    {
        var action = (envelope.Action ?? "move").ToLowerInvariant();
        var nx = Math.Clamp(envelope.X ?? 0.0, 0.0, 1.0);
        var ny = Math.Clamp(envelope.Y ?? 0.0, 0.0, 1.0);
        var absX = (int)Math.Round(nx * 65535.0);
        var absY = (int)Math.Round(ny * 65535.0);
        var button = envelope.Button ?? 0; // 0=left, 1=right, 2=middle

        if (envelope.X.HasValue && envelope.Y.HasValue)
        {
            MoveCursorPhysical(nx, ny);
        }

        var inputs = new List<Input>(5);
        if (envelope.X.HasValue && envelope.Y.HasValue)
        {
            inputs.Add(CreateMouseInput(absX, absY, 0, MouseEventAbsolute | MouseEventMove));
        }

        switch (action)
        {
            case "move":
                break;
            case "down":
                inputs.Add(CreateMouseInput(absX, absY, 0, GetButtonDownFlag(button) | (envelope.X.HasValue ? MouseEventAbsolute : 0u)));
                break;
            case "up":
                inputs.Add(CreateMouseInput(absX, absY, 0, GetButtonUpFlag(button) | (envelope.X.HasValue ? MouseEventAbsolute : 0u)));
                break;
            case "click":
                inputs.Add(CreateMouseInput(absX, absY, 0, GetButtonDownFlag(button)));
                inputs.Add(CreateMouseInput(absX, absY, 0, GetButtonUpFlag(button)));
                break;
            case "dblclick":
                inputs.Add(CreateMouseInput(absX, absY, 0, MouseEventLeftDown));
                inputs.Add(CreateMouseInput(absX, absY, 0, MouseEventLeftUp));
                inputs.Add(CreateMouseInput(absX, absY, 0, MouseEventLeftDown));
                inputs.Add(CreateMouseInput(absX, absY, 0, MouseEventLeftUp));
                break;
            case "scroll":
                var delta = Math.Clamp(envelope.Delta ?? 0, -1200, 1200);
                if (delta != 0)
                {
                    inputs.Add(CreateMouseInput(0, 0, delta, MouseEventWheel));
                }
                break;
        }

        if (inputs.Count > 0)
        {
            SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf<Input>());
        }
    }

    private static void MoveCursorPhysical(double nx, double ny)
    {
        var dc = GetDC(IntPtr.Zero);
        if (dc == IntPtr.Zero) return;
        try
        {
            var width = GetDeviceCaps(dc, DesktopHorzRes);
            var height = GetDeviceCaps(dc, DesktopVertRes);
            if (width <= 0 || height <= 0)
            {
                width = GetDeviceCaps(dc, HorzRes);
                height = GetDeviceCaps(dc, VertRes);
            }
            if (width > 0 && height > 0)
            {
                var px = (int)Math.Round(nx * (width - 1));
                var py = (int)Math.Round(ny * (height - 1));
                SetCursorPos(px, py);
            }
        }
        finally
        {
            ReleaseDC(IntPtr.Zero, dc);
        }
    }

    public void HandleKeyboard(ControlEnvelope envelope)
    {
        if (!string.IsNullOrEmpty(envelope.Text))
        {
            SendUnicodeText(envelope.Text);
            return;
        }

        if (!envelope.KeyCode.HasValue || envelope.KeyCode.Value <= 0 || envelope.KeyCode.Value > 0xFE)
        {
            return;
        }

        var vk = (ushort)envelope.KeyCode.Value;
        var hasModifiers = envelope.Ctrl == true || envelope.Alt == true || envelope.Shift == true || envelope.Meta == true;
        var action = (envelope.Action ?? "press").ToLowerInvariant();

        if (hasModifiers && action == "press")
        {
            var modsDown = new List<Input>(4);
            if (envelope.Ctrl == true) modsDown.Add(CreateKeyInput(VkControl, keyUp: false));
            if (envelope.Alt == true) modsDown.Add(CreateKeyInput(VkMenu, keyUp: false));
            if (envelope.Shift == true) modsDown.Add(CreateKeyInput(VkShift, keyUp: false));
            if (envelope.Meta == true) modsDown.Add(CreateKeyInput(VkLWin, keyUp: false));
            SendInput((uint)modsDown.Count, modsDown.ToArray(), Marshal.SizeOf<Input>());
            Thread.Sleep(15);

            var keyDown = new[] { CreateKeyInput(vk, keyUp: false) };
            SendInput(1, keyDown, Marshal.SizeOf<Input>());
            Thread.Sleep(15);

            var release = new List<Input>(5) { CreateKeyInput(vk, keyUp: true) };
            if (envelope.Meta == true) release.Add(CreateKeyInput(VkLWin, keyUp: true));
            if (envelope.Shift == true) release.Add(CreateKeyInput(VkShift, keyUp: true));
            if (envelope.Alt == true) release.Add(CreateKeyInput(VkMenu, keyUp: true));
            if (envelope.Ctrl == true) release.Add(CreateKeyInput(VkControl, keyUp: true));
            SendInput((uint)release.Count, release.ToArray(), Marshal.SizeOf<Input>());
            return;
        }

        var inputs = new List<Input>(10);
        if (envelope.Ctrl == true) inputs.Add(CreateKeyInput(VkControl, keyUp: false));
        if (envelope.Alt == true) inputs.Add(CreateKeyInput(VkMenu, keyUp: false));
        if (envelope.Shift == true) inputs.Add(CreateKeyInput(VkShift, keyUp: false));
        if (envelope.Meta == true) inputs.Add(CreateKeyInput(VkLWin, keyUp: false));

        if (action == "down")
        {
            inputs.Add(CreateKeyInput(vk, keyUp: false));
        }
        else if (action == "up")
        {
            inputs.Add(CreateKeyInput(vk, keyUp: true));
        }
        else
        {
            inputs.Add(CreateKeyInput(vk, keyUp: false));
            inputs.Add(CreateKeyInput(vk, keyUp: true));
        }

        if (envelope.Meta == true) inputs.Add(CreateKeyInput(VkLWin, keyUp: true));
        if (envelope.Shift == true) inputs.Add(CreateKeyInput(VkShift, keyUp: true));
        if (envelope.Alt == true) inputs.Add(CreateKeyInput(VkMenu, keyUp: true));
        if (envelope.Ctrl == true) inputs.Add(CreateKeyInput(VkControl, keyUp: true));

        SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf<Input>());
    }

    private static void SendUnicodeText(string text)
    {
        if (text.Length > 256)
        {
            text = text[..256];
        }

        var inputs = new List<Input>(text.Length * 2);
        foreach (var ch in text)
        {
            inputs.Add(new Input
            {
                type = InputKeyboard,
                union = new InputUnion
                {
                    ki = new KeybdInput
                    {
                        wVk = 0,
                        wScan = ch,
                        dwFlags = KeyEventUnicode,
                    },
                },
            });
            inputs.Add(new Input
            {
                type = InputKeyboard,
                union = new InputUnion
                {
                    ki = new KeybdInput
                    {
                        wVk = 0,
                        wScan = ch,
                        dwFlags = KeyEventUnicode | KeyEventKeyUp,
                    },
                },
            });
        }

        if (inputs.Count > 0)
        {
            SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf<Input>());
        }
    }

    private static uint GetButtonDownFlag(int button) => button switch
    {
        1 => MouseEventRightDown,
        2 => MouseEventMiddleDown,
        _ => MouseEventLeftDown,
    };

    private static uint GetButtonUpFlag(int button) => button switch
    {
        1 => MouseEventRightUp,
        2 => MouseEventMiddleUp,
        _ => MouseEventLeftUp,
    };

    private static Input CreateMouseInput(int dx, int dy, int mouseData, uint flags) => new()
    {
        type = InputMouse,
        union = new InputUnion
        {
            mi = new MouseInput
            {
                dx = dx,
                dy = dy,
                mouseData = mouseData,
                dwFlags = flags,
            },
        },
    };

    private static Input CreateKeyInput(ushort vk, bool keyUp)
    {
        var flags = keyUp ? KeyEventKeyUp : 0u;
        if (IsExtendedKey(vk))
        {
            flags |= KeyEventExtendedKey;
        }

        return new Input
        {
            type = InputKeyboard,
            union = new InputUnion
            {
                ki = new KeybdInput
                {
                    wVk = vk,
                    wScan = (ushort)MapVirtualKey(vk, 0),
                    dwFlags = flags,
                },
            },
        };
    }

    private static bool IsExtendedKey(ushort vk) => vk is
        0x21 or 0x22 or 0x23 or 0x24 or // PageUp, PageDown, End, Home
        0x25 or 0x26 or 0x27 or 0x28 or // Arrows
        0x2C or 0x2D or 0x2E or         // PrintScreen, Insert, Delete
        0x5B or 0x5C or                 // LWin, RWin
        0xAD or 0xAE or 0xAF or         // Volume Mute, Down, Up
        0xB0 or 0xB1 or 0xB2 or 0xB3;   // Media Next, Prev, Stop, Play/Pause

    [StructLayout(LayoutKind.Sequential)]
    private struct Input
    {
        public uint type;
        public InputUnion union;
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)] public MouseInput mi;
        [FieldOffset(0)] public KeybdInput ki;
        [FieldOffset(0)] public HardwareInput hi;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MouseInput
    {
        public int dx;
        public int dy;
        public int mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KeybdInput
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct HardwareInput
    {
        public uint uMsg;
        public ushort wParamL;
        public ushort wParamH;
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, Input[] pInputs, int cbSize);

    [DllImport("user32.dll")]
    private static extern uint MapVirtualKey(uint uCode, uint uMapType);

    [DllImport("user32.dll")]
    private static extern bool SetCursorPos(int x, int y);

    [DllImport("user32.dll")]
    private static extern IntPtr GetDC(IntPtr hWnd);

    [DllImport("user32.dll")]
    private static extern int ReleaseDC(IntPtr hWnd, IntPtr hDC);

    [DllImport("gdi32.dll")]
    private static extern int GetDeviceCaps(IntPtr hdc, int index);
}
