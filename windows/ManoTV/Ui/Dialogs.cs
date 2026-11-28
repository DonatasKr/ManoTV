using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;

namespace ManoTV
{
    public sealed class DialogHandle
    {
        internal Grid Layer;
        internal Action OnCancel;
        public bool Closed { get; private set; }

        public void Close()
        {
            if (Closed) return;
            Closed = true;
            if (Layer.Parent is Panel p) p.Children.Remove(Layer);
            Dialogs.Stack.Remove(this);
        }

        public void Cancel()
        {
            var c = OnCancel;
            Close();
            c?.Invoke();
        }
    }

    /// <summary>Lango viduje rodomi dialogai (veikia ir virš vaizdo grotuvo).</summary>
    public static class Dialogs
    {
        /// <summary>Grąžina dabartinį dialogų sluoksnį (pagrindinis langas arba grotuvo perdanga).</summary>
        public static Func<Panel> HostProvider;
        internal static readonly List<DialogHandle> Stack = new List<DialogHandle>();

        public static bool IsOpen => Stack.Count > 0;

        static Brush B(string key) => (Brush)Application.Current.FindResource(key);
        static Style S(string key) => (Style)Application.Current.FindResource(key);

        public static void CloseAll()
        {
            foreach (var d in Stack.ToList()) d.Close();
        }

        /// <summary>Esc uždaro viršutinį dialogą.</summary>
        public static bool HandleKey(KeyEventArgs e)
        {
            if (Stack.Count == 0) return false;
            if (e.Key == Key.Escape)
            {
                Stack[Stack.Count - 1].Cancel();
                e.Handled = true;
                return true;
            }
            return false;
        }

        public static DialogHandle Open(string title, UIElement body, double width = 480, Action onCancel = null)
        {
            var host = HostProvider?.Invoke();
            var h = new DialogHandle { OnCancel = onCancel };
            if (host == null) return h;
            var layer = new Grid { Background = new SolidColorBrush(Color.FromArgb(0xB4, 0, 0, 0)) };
            var card = new Border
            {
                Background = B("Panel"),
                CornerRadius = new CornerRadius(18),
                Padding = new Thickness(26, 22, 26, 22),
                Width = width,
                MaxHeight = 820,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                BorderBrush = B("Line"),
                BorderThickness = new Thickness(1),
            };
            var sp = new DockPanel { LastChildFill = true };
            if (!string.IsNullOrEmpty(title))
            {
                var t = new TextBlock { Text = title, FontSize = 20, FontWeight = FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 16), TextTrimming = TextTrimming.None };
                DockPanel.SetDock(t, Dock.Top);
                sp.Children.Add(t);
            }
            sp.Children.Add(body);
            card.Child = sp;
            layer.Children.Add(card);
            layer.MouseLeftButtonDown += (s, e) =>
            {
                if (e.OriginalSource == layer) h.Cancel();
            };
            h.Layer = layer;
            Panel.SetZIndex(layer, 100);
            host.Children.Add(layer);
            Stack.Add(h);
            return h;
        }

        public static Button Button(string text, Action click, bool accent = false)
        {
            var b = new Button { Content = text, Style = S(accent ? "AccentBtn" : "Btn"), Margin = new Thickness(8, 0, 0, 0), MinWidth = 96 };
            b.Click += (s, e) => click();
            return b;
        }

        static StackPanel Buttons(params Button[] bs)
        {
            var p = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 20, 0, 0) };
            foreach (var b in bs) p.Children.Add(b);
            return p;
        }

        public static TextBlock Label(string text) => new TextBlock { Text = text, Style = S("DimText"), Margin = new Thickness(0, 10, 0, 6), TextWrapping = TextWrapping.Wrap };

        // ---------- Patvirtinimas ----------

        public static Task<bool> Confirm(string title, string text, string yes = "Taip", string no = "Atšaukti")
        {
            var tcs = new TaskCompletionSource<bool>();
            var body = new StackPanel();
            if (!string.IsNullOrEmpty(text)) body.Children.Add(new TextBlock { Text = text, TextWrapping = TextWrapping.Wrap, Foreground = B("Dim"), FontSize = 14, TextTrimming = TextTrimming.None });
            DialogHandle h = null;
            body.Children.Add(Buttons(
                Button(no, () => { h.Close(); tcs.TrySetResult(false); }),
                Button(yes, () => { h.Close(); tcs.TrySetResult(true); }, true)));
            h = Open(title, body, 460, () => tcs.TrySetResult(false));
            return tcs.Task;
        }

        // ---------- Teksto įvedimas ----------

        public static Task<string> Input(string title, string initial = "", string hint = "", bool multiline = false)
        {
            var tcs = new TaskCompletionSource<string>();
            var body = new StackPanel();
            if (!string.IsNullOrEmpty(hint)) body.Children.Add(Label(hint));
            var tb = new TextBox { Text = initial ?? "", Tag = "" };
            if (multiline)
            {
                tb.AcceptsReturn = true;
                tb.TextWrapping = TextWrapping.Wrap;
                tb.Height = 160;
                tb.VerticalContentAlignment = VerticalAlignment.Top;
                tb.VerticalScrollBarVisibility = ScrollBarVisibility.Auto;
            }
            body.Children.Add(tb);
            DialogHandle h = null;
            void Ok()
            {
                h.Close();
                tcs.TrySetResult(tb.Text);
            }
            tb.KeyDown += (s, e) =>
            {
                if (e.Key == Key.Enter && !multiline)
                {
                    e.Handled = true;
                    Ok();
                }
            };
            body.Children.Add(Buttons(
                Button("Atšaukti", () => { h.Close(); tcs.TrySetResult(null); }),
                Button("Gerai", Ok, true)));
            h = Open(title, body, multiline ? 640 : 520, () => tcs.TrySetResult(null));
            tb.Loaded += (s, e) =>
            {
                tb.Focus();
                tb.SelectAll();
            };
            return tcs.Task;
        }

        // ---------- Meniu ----------

        public class Item
        {
            public string Text;
            public string Icon;
            public bool Checked;
            public Action Click;
            public Item(string text, Action click, string icon = null, bool check = false)
            {
                Text = text;
                Click = click;
                Icon = icon;
                Checked = check;
            }
        }

        public static DialogHandle Menu(string title, IEnumerable<Item> items, double width = 460)
        {
            var list = new StackPanel();
            DialogHandle h = null;
            foreach (var it in items)
            {
                var row = new Grid();
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(32) });
                row.ColumnDefinitions.Add(new ColumnDefinition());
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var ic = new TextBlock { Text = it.Icon ?? "", Style = S("Ico"), FontSize = 16, Foreground = B("Accent2") };
                var tx = new TextBlock { Text = it.Text, FontSize = 15, VerticalAlignment = VerticalAlignment.Center };
                Grid.SetColumn(tx, 1);
                var ck = new TextBlock { Text = it.Checked ? "\uE73E" : "", Style = S("Ico"), Foreground = B("Accent2") };
                Grid.SetColumn(ck, 2);
                row.Children.Add(ic);
                row.Children.Add(tx);
                row.Children.Add(ck);
                var b = new Button { Content = row, Style = S("Btn"), Background = Brushes.Transparent, HorizontalContentAlignment = HorizontalAlignment.Stretch, Padding = new Thickness(12, 10, 12, 10), Margin = new Thickness(0, 1, 0, 1) };
                b.Template = RowButtonTemplate();
                var click = it.Click;
                b.Click += (s, e) =>
                {
                    h.Close();
                    click?.Invoke();
                };
                list.Children.Add(b);
            }
            var sv = new ScrollViewer { Content = list, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, MaxHeight = 560 };
            h = Open(title, sv, width);
            return h;
        }

        static ControlTemplate rowTpl;

        /// <summary>Mygtukas per visą plotį (turinys ištemptas).</summary>
        public static ControlTemplate RowButtonTemplate()
        {
            if (rowTpl != null) return rowTpl;
            var t = new ControlTemplate(typeof(Button));
            var border = new FrameworkElementFactory(typeof(Border), "b");
            border.SetValue(Border.CornerRadiusProperty, new CornerRadius(10));
            border.SetValue(Border.PaddingProperty, new TemplateBindingExtension(Control.PaddingProperty));
            border.SetValue(Border.BackgroundProperty, Brushes.Transparent);
            var cp = new FrameworkElementFactory(typeof(ContentPresenter));
            cp.SetValue(ContentPresenter.HorizontalAlignmentProperty, HorizontalAlignment.Stretch);
            border.AppendChild(cp);
            t.VisualTree = border;
            var hover = new Trigger { Property = UIElement.IsMouseOverProperty, Value = true };
            hover.Setters.Add(new Setter(Border.BackgroundProperty, B("Panel3"), "b"));
            t.Triggers.Add(hover);
            var focus = new Trigger { Property = UIElement.IsKeyboardFocusedProperty, Value = true };
            focus.Setters.Add(new Setter(Border.BackgroundProperty, B("Panel3"), "b"));
            t.Triggers.Add(focus);
            rowTpl = t;
            return t;
        }

        // ---------- PIN ----------

        /// <summary>PIN įvedimas. Grąžina įvestą PIN arba null.</summary>
        public static Task<string> PinEntry(string title, string hint = null, Func<string, bool> validate = null)
        {
            var tcs = new TaskCompletionSource<string>();
            var body = new StackPanel { HorizontalAlignment = HorizontalAlignment.Stretch };
            if (!string.IsNullOrEmpty(hint)) body.Children.Add(new TextBlock { Text = hint, Style = S("DimText"), TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 12), TextTrimming = TextTrimming.None });
            var pb = new PasswordBox { MaxLength = 8, Margin = new Thickness(0, 0, 0, 6) };
            body.Children.Add(pb);
            var err = new TextBlock { Foreground = B("Live"), FontSize = 13, Margin = new Thickness(0, 4, 0, 8), Visibility = Visibility.Collapsed };
            body.Children.Add(err);
            DialogHandle h = null;
            void Submit()
            {
                var v = pb.Password;
                if (v.Length < 4)
                {
                    err.Text = "PIN turi būti bent 4 skaitmenų";
                    err.Visibility = Visibility.Visible;
                    return;
                }
                if (validate != null && !validate(v))
                {
                    err.Text = "Neteisingas PIN";
                    err.Visibility = Visibility.Visible;
                    pb.Clear();
                    pb.Focus();
                    return;
                }
                h.Close();
                tcs.TrySetResult(v);
            }
            var pad = new UniformGrid { Columns = 3, Margin = new Thickness(0, 6, 0, 0) };
            foreach (var k in new[] { "1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK" })
            {
                var key = k;
                var b = new Button { Content = key, Style = S(key == "OK" ? "AccentBtn" : "Btn"), Margin = new Thickness(4), Height = 52, FontSize = 20, Focusable = false };
                b.Click += (s, e) =>
                {
                    if (key == "OK") Submit();
                    else if (key == "⌫")
                    {
                        if (pb.Password.Length > 0) pb.Password = pb.Password.Substring(0, pb.Password.Length - 1);
                    }
                    else if (pb.Password.Length < 8) pb.Password += key;
                    pb.Focus();
                };
                pad.Children.Add(b);
            }
            body.Children.Add(pad);
            pb.KeyDown += (s, e) =>
            {
                if (e.Key == Key.Enter)
                {
                    e.Handled = true;
                    Submit();
                }
            };
            pb.PreviewTextInput += (s, e) =>
            {
                if (!e.Text.All(char.IsDigit)) e.Handled = true;
            };
            body.Children.Add(Buttons(Button("Atšaukti", () => { h.Close(); tcs.TrySetResult(null); })));
            h = Open(title, body, 380, () => tcs.TrySetResult(null));
            pb.Loaded += (s, e) => pb.Focus();
            return tcs.Task;
        }
    }

    /// <summary>Tėvų kontrolė: PIN tikrinimas su „atrakinta N min.“ langu.</summary>
    public static class Pin
    {
        static long verifiedAt;
        static bool verifiedSession;

        static bool Fresh()
        {
            var m = App.Prefs.D.UnlockMinutes;
            if (m < 0) return verifiedSession;
            if (m == 0) return false;
            return verifiedAt > 0 && Tm.Now() - verifiedAt < m * Tm.Minute;
        }

        public static void MarkVerified()
        {
            verifiedAt = Tm.Now();
            verifiedSession = true;
        }

        public static void Forget()
        {
            verifiedAt = 0;
            verifiedSession = false;
        }

        /// <summary>Jei PIN nustatytas – paprašo jo (nebent neseniai įvestas) ir tada vykdo veiksmą.</summary>
        public static async void Require(string title, Action ok, bool force = false)
        {
            if (!App.Prefs.HasPin || (!force && Fresh()))
            {
                ok();
                return;
            }
            var p = await Dialogs.PinEntry(title, "Įveskite PIN kodą", v => App.Prefs.CheckPin(v));
            if (p == null) return;
            MarkVerified();
            ok();
        }

        /// <summary>Jei PIN dar nenustatytas – pasiūlo nustatyti, kitaip patikrina.</summary>
        public static async void Ensure(Action ok)
        {
            if (App.Prefs.HasPin)
            {
                Require("Įveskite PIN", ok);
                return;
            }
            if (await SetNew()) ok();
        }

        public static async Task<bool> SetNew()
        {
            var a = await Dialogs.PinEntry("Naujas PIN kodas", "Sugalvokite 4–8 skaitmenų PIN. Juo bus užrakinami kanalai ir nustatymai.");
            if (a == null) return false;
            var b = await Dialogs.PinEntry("Pakartokite PIN", null, v => v == a);
            if (b == null) return false;
            App.Prefs.SetPin(a);
            MarkVerified();
            return true;
        }
    }
}
