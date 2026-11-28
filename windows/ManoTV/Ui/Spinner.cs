using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shapes;

namespace ManoTV
{
    /// <summary>Besisukantis krovimo indikatorius.</summary>
    public class Spinner : Grid
    {
        public Spinner()
        {
            Width = 44;
            Height = 44;
            var bg = new Ellipse { Stroke = new SolidColorBrush(Color.FromArgb(0x30, 0xFF, 0xFF, 0xFF)), StrokeThickness = 4 };
            var arc = new Ellipse
            {
                Stroke = (Brush)Application.Current.FindResource("AccentGrad"),
                StrokeThickness = 4,
                StrokeDashArray = new DoubleCollection { 6, 20 },
                StrokeDashCap = PenLineCap.Round,
                RenderTransformOrigin = new Point(0.5, 0.5),
            };
            var rt = new RotateTransform();
            arc.RenderTransform = rt;
            Children.Add(bg);
            Children.Add(arc);
            var anim = new DoubleAnimation(0, 360, new Duration(TimeSpan.FromSeconds(0.9))) { RepeatBehavior = RepeatBehavior.Forever };
            Loaded += (s, e) => rt.BeginAnimation(RotateTransform.AngleProperty, anim);
            Unloaded += (s, e) => rt.BeginAnimation(RotateTransform.AngleProperty, null);
        }
    }
}
