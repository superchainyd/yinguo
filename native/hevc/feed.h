// 送一包、取一帧。解码器在关键帧处会一次交出好几帧，必须全部取走才能继续送，多出来的先排队。
#pragma once
#include <libavcodec/avcodec.h>

#define QUEUE 32
typedef struct { AVCodecContext *ctx; AVFrame *q[QUEUE]; int head, count; } Feeder;

static void feeder_clear(Feeder *d) {
    for (; d->count; d->count--, d->head = (d->head + 1) % QUEUE) av_frame_free(&d->q[d->head]);
}

static int feeder_drain(Feeder *d) {
    while (d->count < QUEUE) {
        AVFrame *f = av_frame_alloc();
        if (!f) return AVERROR(ENOMEM);
        int r = avcodec_receive_frame(d->ctx, f);
        if (r < 0) {
            av_frame_free(&f);
            if (r == AVERROR(EAGAIN) || r == AVERROR_EOF) return 0;
            if (r == AVERROR(ENOMEM)) return r;
            continue; // 这一帧坏了，接着取后面的
        }
        d->q[(d->head + d->count++) % QUEUE] = f;
    }
    return 0;
}

// 返回 1：out 里是按显示顺序的下一帧；0：还没有；负数：不能继续。
static int feeder_step(Feeder *d, const AVPacket *pkt, AVFrame *out) {
    int sent = avcodec_send_packet(d->ctx, pkt);
    int r = feeder_drain(d);
    if (r < 0) return r;
    if (sent == AVERROR(EAGAIN)) {
        sent = avcodec_send_packet(d->ctx, pkt);
        if ((r = feeder_drain(d)) < 0) return r;
    }
    if (sent == AVERROR(ENOMEM)) return sent;
    if (!d->count) return 0;
    av_frame_move_ref(out, d->q[d->head]);
    av_frame_free(&d->q[d->head]);
    d->head = (d->head + 1) % QUEUE;
    d->count--;
    return 1;
}
