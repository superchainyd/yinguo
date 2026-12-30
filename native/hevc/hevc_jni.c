// H.265 软件解码：给系统里没有 H.265 解码器的车机用（例如部分 8295），视频和 HEIC 封面共用。
#include <android/native_window_jni.h>
#include <jni.h>
#include <libavcodec/avcodec.h>
#include <libavutil/imgutils.h>
#include <string.h>
#include "feed.h"

#define FN(name) JNICALL Java_com_kankan_duanju_player_Hevc_##name
#define YV12 0x32315659

static AVCodecContext *open_ctx(const uint8_t *extra, int size, int threads) {
    AVCodecContext *c = avcodec_alloc_context3(avcodec_find_decoder(AV_CODEC_ID_HEVC));
    if (!c) return NULL;
    if (size > 0) {
        c->extradata = av_mallocz(size + AV_INPUT_BUFFER_PADDING_SIZE);
        if (!c->extradata) { avcodec_free_context(&c); return NULL; }
        memcpy(c->extradata, extra, size);
        c->extradata_size = size;
    }
    c->thread_count = threads;
    c->thread_type = FF_THREAD_FRAME;
    if (avcodec_open2(c, NULL, NULL) < 0) avcodec_free_context(&c);
    return c;
}

static int is_420(const AVFrame *f) { return f->format == AV_PIX_FMT_YUV420P || f->format == AV_PIX_FMT_YUVJ420P; }

JNIEXPORT jlong FN(open)(JNIEnv *env, jobject o, jbyteArray extra, jint threads) {
    jsize n = (*env)->GetArrayLength(env, extra);
    jbyte *p = (*env)->GetByteArrayElements(env, extra, NULL);
    if (!p) return 0;
    AVCodecContext *c = open_ctx((uint8_t *) p, n, threads);
    (*env)->ReleaseByteArrayElements(env, extra, p, JNI_ABORT);
    if (!c) return 0;
    Feeder *d = av_mallocz(sizeof(Feeder));
    if (!d) { avcodec_free_context(&c); return 0; }
    d->ctx = c;
    return (jlong) d;
}

JNIEXPORT void FN(close)(JNIEnv *env, jobject o, jlong h) {
    Feeder *d = (Feeder *) h;
    feeder_clear(d);
    avcodec_free_context(&d->ctx);
    av_free(d);
}
JNIEXPORT void FN(flush)(JNIEnv *env, jobject o, jlong h) {
    Feeder *d = (Feeder *) h;
    feeder_clear(d);
    avcodec_flush_buffers(d->ctx);
}
JNIEXPORT jlong FN(newFrame)(JNIEnv *env, jobject o) { return (jlong) av_frame_alloc(); }
JNIEXPORT void FN(freeFrame)(JNIEnv *env, jobject o, jlong f) { AVFrame *p = (AVFrame *) f; av_frame_free(&p); }
JNIEXPORT void FN(clearFrame)(JNIEnv *env, jobject o, jlong f) { av_frame_unref((AVFrame *) f); }

// 送一帧数据进去、最多取一帧画面出来。返回 1 有画面，0 还没有，负数不能继续。info = {时间, 宽, 高}。
JNIEXPORT jint FN(decode)(JNIEnv *env, jobject o, jlong h, jobject data, jint size, jlong pts, jlong frame, jlongArray info) {
    AVFrame *f = (AVFrame *) frame;
    uint8_t *src = (*env)->GetDirectBufferAddress(env, data);
    AVPacket *pkt = av_packet_alloc();
    if (!src || !pkt || av_new_packet(pkt, size) < 0) { av_packet_free(&pkt); return AVERROR(ENOMEM); }
    memcpy(pkt->data, src, size);
    pkt->pts = pts;
    int got = feeder_step((Feeder *) h, pkt, f);
    av_packet_free(&pkt);
    if (got <= 0) return got;
    if (!is_420(f)) { av_frame_unref(f); return AVERROR_PATCHWELCOME; }
    jlong v[3] = {f->pts, f->width, f->height};
    (*env)->SetLongArrayRegion(env, info, 0, 3, v);
    return 1;
}

static void copy_plane(uint8_t *dst, int ds, const uint8_t *src, int ss, int w, int h) {
    for (int y = 0; y < h; y++) memcpy(dst + (size_t) y * ds, src + (ptrdiff_t) y * ss, w);
}

static inline uint8_t u8(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }

// 安卓 12 不收 BT.709 标记，会一律按 BT.601 显示，偏色；拷贝时顺手换算成 601。
static void copy_709_to_601(uint8_t *restrict y, int ys, uint8_t *restrict u, uint8_t *restrict v, int cs, const AVFrame *f) {
    int w = f->width, h = f->height, cw = (w + 1) / 2;
    for (int r = 0; r < h; r++) {
        const uint8_t *restrict sy = f->data[0] + (ptrdiff_t) r * f->linesize[0];
        const uint8_t *restrict su = f->data[1] + (ptrdiff_t) (r / 2) * f->linesize[1];
        const uint8_t *restrict sv = f->data[2] + (ptrdiff_t) (r / 2) * f->linesize[2];
        uint8_t *restrict dy = y + (size_t) r * ys;
        for (int x = 0; x < w / 2; x++) {
            int d = (26 * (su[x] - 128) + 50 * (sv[x] - 128) + 128) >> 8;
            dy[2 * x] = u8(sy[2 * x] + d);
            dy[2 * x + 1] = u8(sy[2 * x + 1] + d);
        }
        if (w & 1) dy[w - 1] = sy[w - 1];
        if (r & 1) continue;
        uint8_t *restrict du = u + (size_t) (r / 2) * cs, *restrict dv = v + (size_t) (r / 2) * cs;
        for (int x = 0; x < cw; x++) {
            int b = su[x] - 128, c = sv[x] - 128;
            du[x] = u8(((127 * b - 14 * c + 64) >> 7) + 128);
            dv[x] = u8(((126 * c - 9 * b + 64) >> 7) + 128);
        }
    }
}

JNIEXPORT jint FN(render)(JNIEnv *env, jobject o, jlong frame, jobject surface) {
    AVFrame *f = (AVFrame *) frame;
    ANativeWindow *win = ANativeWindow_fromSurface(env, surface);
    if (!win) return -1;
    int w = f->width, h = f->height, ret = -1;
    if (ANativeWindow_getWidth(win) != w || ANativeWindow_getHeight(win) != h || ANativeWindow_getFormat(win) != YV12)
        ANativeWindow_setBuffersGeometry(win, w, h, YV12);
    int sd = f->colorspace == AVCOL_SPC_SMPTE170M || f->colorspace == AVCOL_SPC_BT470BG;
    int tagged = ANativeWindow_setBuffersDataSpace(win, sd ? ADATASPACE_BT601_625 : ADATASPACE_BT709) == 0;
    ANativeWindow_Buffer b;
    if (ANativeWindow_lock(win, &b, NULL) == 0) {
        if (b.width >= w && b.height >= h) {
            uint8_t *y = b.bits;
            int cs = (b.stride / 2 + 15) & ~15, ch = (b.height + 1) / 2;
            uint8_t *v = y + (size_t) b.stride * b.height, *u = v + (size_t) cs * ch;
            if (sd || tagged) {
                copy_plane(y, b.stride, f->data[0], f->linesize[0], w, h);
                copy_plane(v, cs, f->data[2], f->linesize[2], (w + 1) / 2, (h + 1) / 2);
                copy_plane(u, cs, f->data[1], f->linesize[1], (w + 1) / 2, (h + 1) / 2);
            } else copy_709_to_601(y, b.stride, u, v, cs, f);
            ret = 0;
        }
        ANativeWindow_unlockAndPost(win);
    }
    ANativeWindow_release(win);
    return ret;
}

// 解一张静态图，返回 ARGB 像素；size = {宽, 高}。
JNIEXPORT jintArray FN(still)(JNIEnv *env, jobject o, jbyteArray config, jbyteArray data, jintArray size) {
    jsize cn = (*env)->GetArrayLength(env, config), n = (*env)->GetArrayLength(env, data);
    jintArray out = NULL;
    AVCodecContext *c = NULL;
    AVPacket *pkt = av_packet_alloc();
    AVFrame *f = av_frame_alloc();
    jbyte *cfg = (*env)->GetByteArrayElements(env, config, NULL);
    if (cfg) c = open_ctx((uint8_t *) cfg, cn, 1);
    if (cfg) (*env)->ReleaseByteArrayElements(env, config, cfg, JNI_ABORT);
    if (!c || !pkt || !f || av_new_packet(pkt, n) < 0) goto done;
    (*env)->GetByteArrayRegion(env, data, 0, n, (jbyte *) pkt->data);
    if (avcodec_send_packet(c, pkt) < 0) goto done;
    avcodec_send_packet(c, NULL);
    if (avcodec_receive_frame(c, f) < 0 || !is_420(f)) goto done;

    int w = f->width, h = f->height;
    out = (*env)->NewIntArray(env, w * h);
    if (!out) goto done;
    jint *px = (*env)->GetPrimitiveArrayCritical(env, out, NULL);
    if (!px) { out = NULL; goto done; }
    int full = f->color_range == AVCOL_RANGE_JPEG || f->format == AV_PIX_FMT_YUVJ420P;
    int hd = f->colorspace == AVCOL_SPC_BT709;
    int ym = full ? 65536 : 76309, yo = full ? 0 : 16;
    double k = full ? 1.0 : 255.0 / 224.0;
    int rv = (int) ((hd ? 1.5748 : 1.402) * k * 65536), bu = (int) ((hd ? 1.8556 : 1.772) * k * 65536);
    int gu = (int) ((hd ? 0.187324 : 0.344136) * k * 65536), gv = (int) ((hd ? 0.468124 : 0.714136) * k * 65536);
    for (int y = 0; y < h; y++) {
        const uint8_t *py = f->data[0] + (ptrdiff_t) y * f->linesize[0];
        const uint8_t *pu = f->data[1] + (ptrdiff_t) (y / 2) * f->linesize[1], *pv = f->data[2] + (ptrdiff_t) (y / 2) * f->linesize[2];
        for (int x = 0; x < w; x++) {
            int l = (py[x] - yo) * ym + 32768, u = pu[x / 2] - 128, v = pv[x / 2] - 128;
            px[(size_t) y * w + x] = (jint) (0xFF000000u | u8((l + rv * v) >> 16) << 16
                | u8((l - gu * u - gv * v) >> 16) << 8 | u8((l + bu * u) >> 16));
        }
    }
    (*env)->ReleasePrimitiveArrayCritical(env, out, px, 0);
    jint wh[2] = {w, h};
    (*env)->SetIntArrayRegion(env, size, 0, 2, wh);
done:
    av_frame_free(&f);
    av_packet_free(&pkt);
    avcodec_free_context(&c);
    return out;
}
