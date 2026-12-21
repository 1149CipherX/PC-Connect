using System.Windows;

namespace PcConnect.WindowsHost.Services;

/// <summary>
/// Synchronizes text clipboard updates safely via the WPF Dispatcher with loop prevention.
/// </summary>
public sealed class WindowsClipboardService : IDisposable
{
    private readonly object _gate = new();
    private CancellationTokenSource? _cts;
    private Task? _pollTask;
    private string? _lastSeenText;

    public void Start(Action<string> onLocalClipboardChanged)
    {
        Stop();
        _cts = new CancellationTokenSource();
        var token = _cts.Token;
        _pollTask = Task.Run(() => PollLoopAsync(onLocalClipboardChanged, token));
    }

    public void Stop()
    {
        _cts?.Cancel();
        try { _pollTask?.Wait(300); } catch { }
        _cts?.Dispose();
        _cts = null;
        _pollTask = null;
    }

    public void ApplyRemoteClipboard(string text)
    {
        if (text.Length > 64 * 1024)
        {
            text = text[..(64 * 1024)];
        }

        lock (_gate)
        {
            _lastSeenText = text;
        }

        var dispatcher = System.Windows.Application.Current?.Dispatcher;
        if (dispatcher is null)
        {
            return;
        }

        dispatcher.BeginInvoke(() =>
        {
            try
            {
                System.Windows.Clipboard.SetText(text);
            }
            catch
            {
                // Clipboard can be temporarily locked by another Windows process.
            }
        });
    }

    private async Task PollLoopAsync(Action<string> onLocalClipboardChanged, CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            try
            {
                await Task.Delay(500, token).ConfigureAwait(false);
                var dispatcher = System.Windows.Application.Current?.Dispatcher;
                if (dispatcher is null)
                {
                    continue;
                }

                var current = await dispatcher.InvokeAsync(() =>
                {
                    try
                    {
                        return System.Windows.Clipboard.ContainsText() ? System.Windows.Clipboard.GetText() : null;
                    }
                    catch
                    {
                        return null;
                    }
                });

                if (string.IsNullOrEmpty(current) || current.Length > 64 * 1024)
                {
                    continue;
                }

                var changed = false;
                lock (_gate)
                {
                    if (!string.Equals(current, _lastSeenText, StringComparison.Ordinal))
                    {
                        _lastSeenText = current;
                        changed = true;
                    }
                }

                if (changed)
                {
                    onLocalClipboardChanged(current);
                }
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch
            {
                // Ignore transient clipboard/dispatcher failures.
            }
        }
    }

    public void Dispose() => Stop();
}
