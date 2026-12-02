package com.deepslate.yhcl;

import javafx.animation.AnimationTimer;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;

/**
 * 加载动画：扁平剪影风格的旧版 Forge 锤子砸铁砧（纯色块、无描边、无渐变）。
 * 层级：铁砧 → 砧上金属块 → 火花 → 锤子（最前压住金属块）。
 * 关键节奏：高举停留 → ease-in 快速砸下 → 命中停顿（金属块下沉回弹、迸出火花）→ ease-out 抬回。
 * 配色与启动器一致：钢蓝灰剪影 + 主题青绿热铁与火花。
 */
final class ForgeSplash {

    private static final int W = 200, H = 180;
    private static final double CYCLE = 2.0;            // 一轮秒数

    /* 时间轴（相位 0~1） */
    private static final double FALL_A = 0.28, FALL_B = 0.345;   // 砸下（高举停留约 0.6 秒）
    private static final double HIT_B = 0.695;                   // 命中停顿结束
    private static final double RISE_B = 0.97;                   // 抬回结束

    /* 造型 */
    private static final double PIVOT_X = 190, PIVOT_Y = 68;     // 柄端枢轴（画面右上方）
    private static final double ANGLE_REST = 38, ANGLE_HIT = 0;  // 高举/命中时的柄角
    private static final double HANDLE_LEN = 60, HANDLE_W = 9;   // 长柄
    private static final double HEAD_LEN = 24, HEAD_H = 36;      // 矩形锤头
    private static final double SPARK_LIFE = 0.30;               // 火花存活秒数

    private static final Color IRON = Color.web("#3E566B");      // 铁砧/锤子
    private static final Color HOT = Color.web("#2DD4BF");       // 金属块
    private static final Color SPARK = Color.web("#99F6E4");     // 火花

    /** 7 颗火花：{角度(度), 速度(px/s), 大小} */
    private static final double[][] SPARKS = {
            {186, 150, 5.6}, {197, 132, 5.0}, {208, 158, 6.0}, {219, 124, 4.6},
            {230, 146, 5.4}, {241, 128, 4.8}, {252, 152, 5.6}
    };

    private final Canvas canvas = new Canvas(W, H);
    private final AnimationTimer timer;
    private double t;
    private long lastNs;
    private boolean running;

    ForgeSplash() {
        canvas.getGraphicsContext2D().setImageSmoothing(false);
        timer = new AnimationTimer() {
            @Override public void handle(long now) {
                if (lastNs == 0) lastNs = now;
                double dt = Math.min(0.05, (now - lastNs) / 1e9);
                lastNs = now;
                t = (t + dt / CYCLE) % 1.0;
                draw(t);
            }
            @Override public void start() { lastNs = 0; super.start(); }
        };
        draw(0);
    }

    Node node() { return canvas; }

    void play() {
        if (!running) {
            running = true;
            lastNs = 0;
            timer.start();
        }
    }

    void pause() {
        running = false;
        timer.stop();
    }

    private void draw(double p) {
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.clearRect(0, 0, W, H);   // 透明背景，融进启动器页面

        double squash = squashOf(p);       // 命中时金属块压扁 2px
        double angle = angleOf(p);         // 锤子柄角

        drawAnvil(g);
        drawBlock(g, squash);
        drawSparks(g, p, squash);
        drawHammer(g, angle, squash);
    }

    /** 命中压扁程度 0~1：抬锤时回弹到 0 */
    private static double squashOf(double p) {
        if (p < FALL_B) return 0;
        if (p < HIT_B) return 1;
        if (p < RISE_B) {
            double k = (p - HIT_B) / (RISE_B - HIT_B);
            return 1 - k * k;
        }
        return 0;
    }

    /** 高举停留 → ease-in 砸下 → 命中停顿 → ease-out 抬回 */
    private static double angleOf(double p) {
        if (p < FALL_A) return ANGLE_REST;
        if (p < FALL_B) {
            double k = (p - FALL_A) / (FALL_B - FALL_A);
            return ANGLE_REST + (ANGLE_HIT - ANGLE_REST) * k * k;
        }
        if (p < HIT_B) return ANGLE_HIT;
        if (p < RISE_B) {
            double k = (p - HIT_B) / (RISE_B - HIT_B);
            double e = 1 - (1 - k) * (1 - k);
            return ANGLE_HIT + (ANGLE_REST - ANGLE_HIT) * e;
        }
        return ANGLE_REST;
    }

    /** 铁砧：左尖砧角、右宽砧面、细腰、带中缝的四足底座 */
    private void drawAnvil(GraphicsContext g) {
        g.setFill(IRON);
        // 加厚且收短的砧面 + 左侧短尖角
        g.beginPath();
        g.moveTo(16, 115);
        g.lineTo(32, 104);
        g.lineTo(142, 104);
        g.lineTo(142, 126);
        g.lineTo(32, 126);
        g.closePath();
        g.fill();
        // 细腰
        g.fillPolygon(new double[]{76, 104, 100, 80}, new double[]{126, 126, 148, 148}, 4);
        // 底座（底部中缝形成两只脚）
        g.beginPath();
        g.moveTo(60, 148);
        g.lineTo(140, 148);
        g.lineTo(144, 172);
        g.lineTo(114, 172);
        g.lineTo(114, 160);
        g.lineTo(86, 160);
        g.lineTo(86, 172);
        g.lineTo(56, 172);
        g.closePath();
        g.fill();
    }

    /** 砧面上窄下宽的金属块：被砸时纵向压扁、横向鼓出（体积感），底边始终贴着砧面，不穿模 */
    private void drawBlock(GraphicsContext g, double squash) {
        double s = squash;
        g.setFill(HOT);
        g.fillPolygon(new double[]{102 - 1.5 * s, 134 + 1.5 * s, 140 + 2 * s, 96 - 2 * s},
                new double[]{86 + 3 * s, 86 + 3 * s, 104, 104}, 4);
    }

    /** 命中瞬间向左上扇形迸出的三角形火花，0.3 秒内缩小消失 */
    private void drawSparks(GraphicsContext g, double p, double squash) {
        if (p < FALL_B) return;
        double age = (p - FALL_B) * CYCLE;
        if (age > SPARK_LIFE) return;
        double k = age / SPARK_LIFE;              // 0→1
        double ox = 100, oy = 86 + 3 * squash;    // 金属块左上角
        g.setFill(SPARK);
        for (double[] s : SPARKS) {
            double rad = Math.toRadians(s[0]);
            double d = s[1] * age;
            double x = ox + Math.cos(rad) * d;
            double y = oy + Math.sin(rad) * d;
            double size = s[2] * (1 - k);
            if (size <= 0.3) continue;
            g.save();
            g.translate(x, y);
            g.rotate(s[0] + 90);                  // 三角尖朝飞行方向
            g.fillPolygon(new double[]{0, -size, size}, new double[]{-size, size, size}, 3);
            g.restore();
        }
    }

    /** 锤子：柄端固定在右上方枢轴，绕枢轴摆动 */
    private void drawHammer(GraphicsContext g, double angle, double squash) {
        g.setFill(IRON);
        g.save();
        // 锤头随金属块一起下压 3px，保持贴合又不互相穿插
        g.translate(PIVOT_X, PIVOT_Y + 3 * squash);
        g.rotate(angle);
        // 长柄（本地坐标沿 -x 方向伸出）
        g.fillRect(-HANDLE_LEN, -HANDLE_W / 2, HANDLE_LEN, HANDLE_W);
        // 矩形锤头，压在金属块之上
        g.fillRect(-HANDLE_LEN - HEAD_LEN, -HEAD_H / 2, HEAD_LEN, HEAD_H);
        g.restore();
    }
}
