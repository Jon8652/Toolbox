# Bundled FFmpeg capabilities

Toolbox uses `dev.ffmpegkit-maintained:ffmpeg-kit-min:8.1.9` for Video and Audio. Convert reuses both engines. The native runtime reports FFmpeg n8.1.3. The Android 15 x86_64 instrumentation suite captured these registrations directly from the shipping AAR using `-decoders`, `-encoders`, `-demuxers` and `-muxers`. The arm64-v8a package uses the same Min configuration. MediaCodec entries depend on hardware or Android-provided codec implementations on the device.

## Available Video tools

| Operation | Source | Export | Behavior |
| --- | --- | --- | --- |
| Mute video | Classic MP4 with H.264, HEVC or MPEG-4 Part 2 video | Silent MP4 | Copy the selected picture track's samples, declared duration, sample timing, edits and display rotation. Other tracks are omitted. |
| Extract video audio | MP4 with a supported picture track and AAC as the first soundtrack | M4A | Copy the first AAC soundtrack. |
| Single-clip edits, merge, montage, batch | MP4 or Matroska with H.264, HEVC or MPEG-4 Part 2 video and optional AAC as the first soundtrack | MP4, or MKV for conversion | Encode the first supported moving picture and the first soundtrack. Alternate angles, extra soundtracks, subtitles and timed metadata are omitted. Split and batch package numbered outputs in a ZIP. |
| GIF and frame export | Same video inputs | Animated GIF or ZIP of PNGs | Native GIF and PNG encoders with explicit frame sampling. |
| Photo slideshow | 2–16 ordered still images | Silent MP4 | The image engine orients and fits each photo. FFmpeg reads the staged PNGs, holds each for the selected duration and encodes MPEG-4 Part 2 at 12 fps. |
| Storyboard | Supported MP4 or Matroska video | Timestamped PNG | Android's platform frame retriever and bitmap renderer create the grid. |
| Watermarks and burned captions | Same video inputs plus local PNG, SRT or WebVTT | MP4 | Native overlay filter composites PNGs. Android renders subtitle glyphs locally. |
| Add, replace or mix sound | Same video inputs plus M4A or ADTS AAC | MP4 | AAC decode, mixing and AAC encode. |

The app selects demuxers explicitly and uses local file descriptors or pinned local files. The track-copy tools accept an MP4 that declares one of these major or compatible brands: isom, iso2–iso9, mp41, mp42, avc1, hvc1, hev1 or M4V. For one video sample description, mute restores source timing tables and unit-rate edit lists after remuxing. For multiple supported descriptions, it copies the picture chunks and rewrites their offsets, preserving the original sample-to-description mapping. The extractor and FFmpeg accept up to 64 streams. Fragmented MP4 and protected video remain outside the mute timeline reader.

Compression decodes input up to 4,096 pixels on either side and 8,847,360 pixels per picture. If the source exceeds the 2,048-pixel/2.1 MP edit envelope, it fits within 1920 × 1080 in landscape or 1080 × 1920 in portrait. The output is 8-bit MPEG-4 Part 2. HDR metadata and dynamic tone mapping are outside this conversion. Device tests cover a 3840 × 2160 HEVC clip with two AAC tracks and timed text, decoder-description switches, leading empty edits, B-frames and variable sample durations. [Video support matrix](../../docs/support-matrix.md#video-support-matrix)

## Available Audio tools

Conversion, trim and sample-peak normalization accept MP3, native FLAC, PCM WAV, AAC in M4A or ADTS, and Vorbis in Ogg. Inputs must contain one unencrypted mono or stereo audio track. Outputs use the native `pcm_s16le`, `flac`, `aac` or `vorbis` encoder in the WAV, FLAC, M4A or Ogg container respectively. The Vorbis encoder requires stereo output and FFmpeg's experimental encoder option. The MP3 decoder is available, and the package includes no MP3 encoder. [Audio support matrix](../../docs/support-matrix.md#audio-support-matrix)

## Native package

The AAR download is 17,140,030 bytes. It contains 20 shared libraries occupying 38,281,008 bytes before ZIP compression, split across arm64-v8a and x86_64. Every ELF load segment in both ABIs uses 16 KiB alignment. The Min build links Android zlib and supports MediaCodec. It excludes external encoder libraries such as libx264, libx265 and libmp3lame. The full registration lists below describe the engine shipped in the APK.

The GPL and LGPL texts, third-party notices, corresponding source revisions and relinking instructions are in the app's license assets. [Source and redistribution](../../app/src/main/assets/licenses/FFmpegKit-SOURCE.txt) · [Upstream build provenance](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)

## Decoders

**Video (285 registrations)**

```text
012v 4xm 8bps aasc agm aic alias_pix amv anm ansi apng apv arbc argo asv1 asv2 aura aura2 av1
av1_mediacodec avrn avrp avs avui bethsoftvid bfi binkvideo bintext bitpacked bmp bmv_video
brender_pix c93 cavs cdgraphics cdtoons cdxl cfhd cinepak clearvideo cljr cllc eacmv cpia cri
camstudio cyuv dds dfa dirac dnxhd dpx dsicinvideo dvvideo dxa dxtory dxv escape124 escape130 exr
ffv1 ffvhuff fic fits flashsv flashsv2 flic flv fmvc fraps frwu g2m gdv gem gif h261 h263
h263_v4l2m2m h263i h263p h264 h264_v4l2m2m h264_mediacodec hap hdr hevc hevc_v4l2m2m
hevc_mediacodec hnm4video hq_hqa hqx huffyuv hymt idcinvideo idf iff imm4 imm5 indeo2 indeo3
indeo4 indeo5 interplayvideo ipu jpeg2000 jpegls jv kgv1 kmvc lagarith lead loco lscr m101 eamad
magicyuv mdec media100 mimic mjpeg mjpegb mmvideo mobiclip motionpixels mpeg1video mpeg1_v4l2m2m
mpeg2video mpegvideo mpeg2_v4l2m2m mpeg2_mediacodec mpeg4 mpeg4_v4l2m2m mpeg4_mediacodec msa1 mscc
msmpeg4v1 msmpeg4v2 msmpeg4 msp2 msrle mss1 mss2 msvideo1 mszh mts2 mv30 mvc1 mvc2 mvdv mvha mwsc
mxpeg notchlc nuv paf_video pam pbm pcx pdv pfm pgm pgmyuv pgx phm photocd pictor pixlet png ppm
prores prores_raw prosumer psd ptx qdraw qoi qpeg qtrle r10k r210 rasc rawvideo rl2 roqvideo rpza
rscc rtv1 rv10 rv20 rv30 rv40 rv60 sanm scpr screenpresso sga sgi sgirle sheervideo simbiosis_imx
smackvid smc smvjpeg snow sp5x speedhq srgc sunrast svq1 svq3 targa targa_y216 tdsc eatgq eatgv
theora thp tiertexseqvideo tiff tmv eatqi truemotion1 truemotion2 truemotion2rt camtasia tscc2 txd
ultimotion utvideo v210 v210x v308 v408 v410 vb vble vbn vc1 vc1_v4l2m2m vc1image vcr1 xl vmdvideo
vmix vmnc vnull vp3 vp4 vp5 vp6 vp6a vp6f vp7 vp8 vp8_v4l2m2m vp8_mediacodec vp9 vp9_v4l2m2m
vp9_mediacodec vqc vvc wbmp wcmv webp wmv1 wmv2 wmv3 wmv3image wnv1 wrapped_avframe vqavideo
xan_wc3 xan_wc4 xbin xbm xface xpm xwd y41p ylc yop yuv4 zerocodec zlib zmbv
```

**Audio (215 registrations)**

```text
8svx_exp 8svx_fib aac aac_fixed aac_mediacodec aac_latm ac3 ac3_fixed acelp.kelvin adpcm_4xm
adpcm_adx adpcm_afc adpcm_agm adpcm_aica adpcm_argo adpcm_ct adpcm_dtk adpcm_ea adpcm_ea_maxis_xa
adpcm_ea_r1 adpcm_ea_r2 adpcm_ea_r3 adpcm_ea_xas g722 g726 g726le adpcm_ima_acorn adpcm_ima_alp
adpcm_ima_amv adpcm_ima_apc adpcm_ima_apm adpcm_ima_cunning adpcm_ima_dat4 adpcm_ima_dk3
adpcm_ima_dk4 adpcm_ima_ea_eacs adpcm_ima_ea_sead adpcm_ima_iss adpcm_ima_moflex adpcm_ima_mtf
adpcm_ima_oki adpcm_ima_qt adpcm_ima_rad adpcm_ima_smjpeg adpcm_ima_ssi adpcm_ima_wav adpcm_ima_ws
adpcm_ima_xbox adpcm_ms adpcm_mtaf adpcm_psx adpcm_sanyo adpcm_sbpro_2 adpcm_sbpro_3 adpcm_sbpro_4
adpcm_swf adpcm_thp adpcm_thp_le adpcm_vima adpcm_xa adpcm_xmd adpcm_yamaha adpcm_zork alac amrnb
amrnb_mediacodec amrwb amrwb_mediacodec anull apac ape aptx aptx_hd atrac1 atrac3 atrac3al
atrac3plus atrac3plusal atrac9 on2avc binkaudio_dct binkaudio_rdft bmv_audio bonk cbd2_dpcm
comfortnoise cook derf_dpcm dfpwm dolby_e dsd_lsbf dsd_lsbf_planar dsd_msbf dsd_msbf_planar
dsicinaudio dss_sp dst dca dvaudio eac3 evrc fastaudio flac ftr g723_1 g728 g729 gremlin_dpcm gsm
gsm_ms hca hcom iac ilbc imc interplay_dpcm interplayacm mace3 mace6 metasound misc4 mlp mp1
mp1float mp2 mp2float mp3float mp3 mp3_mediacodec mp3adufloat mp3adu mp3on4float mp3on4 als
msnsiren mpc7 mpc8 nellymoser opus osq paf_audio pcm_alaw pcm_bluray pcm_dvd pcm_f16le pcm_f24le
pcm_f32be pcm_f32le pcm_f64be pcm_f64le pcm_lxf pcm_mulaw pcm_s16be pcm_s16be_planar pcm_s16le
pcm_s16le_planar pcm_s24be pcm_s24daud pcm_s24le pcm_s24le_planar pcm_s32be pcm_s32le
pcm_s32le_planar pcm_s64be pcm_s64le pcm_s8 pcm_s8_planar pcm_sga pcm_u16be pcm_u16le pcm_u24be
pcm_u24le pcm_u32be pcm_u32le pcm_u8 pcm_vidc qcelp qdm2 qdmc qoa real_144 real_288 ralf rka
roq_dpcm s302m sbc sdx2_dpcm shorten sipr siren smackaud sol_dpcm sonic speex tak truehd
truespeech tta twinvq vmdaudio vorbis wady_dpcm wavarc wavesynth wavpack ws_snd1 wmalossless
wmapro wmav1 wmav2 wmavoice xan_dpcm xma1 xma2
```

**Subtitle (22 registrations)**

```text
ssa ass dvbsub dvdsub cc_dec pgssub jacosub microdvd mov_text mpl2 pjs realtext sami stl srt
subrip subviewer subviewer1 text vplayer webvtt xsub
```

## Encoders

**Video (102 registrations)**

```text
a64multi a64multi5 alias_pix amv apng asv1 asv2 av1_mediacodec avrp avui bitpacked bmp cfhd
cinepak cljr vc2 dnxhd dpx dvvideo dxv exr ffv1 ffvhuff fits flashsv flashsv2 flv gif h261 h263
h263_v4l2m2m h263p h264_mediacodec h264_v4l2m2m hdr hevc_mediacodec hevc_v4l2m2m huffyuv jpeg2000
jpegls ljpeg magicyuv mjpeg mpeg1video mpeg2video mpeg4 mpeg4_mediacodec mpeg4_v4l2m2m msmpeg4v2
msmpeg4 msrle msvideo1 pam pbm pcx pfm pgm pgmyuv phm png ppm prores prores_aw prores_ks qoi qtrle
r10k r210 rawvideo roqvideo rpza rv10 rv20 sgi smc snow speedhq sunrast svq1 targa tiff utvideo
v210 v308 v408 v410 vbn vnull vp8_mediacodec vp8_v4l2m2m vp9_mediacodec wbmp wmv1 wmv2
wrapped_avframe xbm xface xwd y41p yuv4 zlib zmbv
```

**Audio (74 registrations)**

```text
aac ac3 ac3_fixed adpcm_adx adpcm_argo g722 g726 g726le adpcm_ima_alp adpcm_ima_amv adpcm_ima_apm
adpcm_ima_qt adpcm_ima_ssi adpcm_ima_wav adpcm_ima_ws adpcm_ms adpcm_swf adpcm_yamaha alac anull
aptx aptx_hd comfortnoise dfpwm dca eac3 flac g723_1 mlp mp2 mp2fixed nellymoser opus pcm_alaw
pcm_bluray pcm_dvd pcm_f32be pcm_f32le pcm_f64be pcm_f64le pcm_mulaw pcm_s16be pcm_s16be_planar
pcm_s16le pcm_s16le_planar pcm_s24be pcm_s24daud pcm_s24le pcm_s24le_planar pcm_s32be pcm_s32le
pcm_s32le_planar pcm_s64be pcm_s64le pcm_s8 pcm_s8_planar pcm_u16be pcm_u16le pcm_u24be pcm_u24le
pcm_u32be pcm_u32le pcm_u8 pcm_vidc real_144 roq_dpcm s302m sbc truehd tta vorbis wavpack wmav1
wmav2
```

**Subtitle (11 registrations)**

```text
ssa ass dvbsub dvdsub mov_text srt subrip text ttml webvtt xsub
```

## Demuxers

**Formats (361 registrations)**

```text
3dostr 4xm aa aac aax ac3 ac4 ace acm act adf adp ads adx aea afc aiff aix alaw alias_pix alp amr
amrnb amrwb android_camera anm apac apc ape apm apng aptx aptx_hd apv aqtitle argo_asf argo_brp
argo_cvg asf asf_o ass ast au av1 avi avr avs avs2 avs3 bethsoftvid bfi bfstm bin bink binka bit
bitpacked bmp_pipe bmv boa bonk brender_pix brstm c93 caf cavsvideo cdg cdxl cine codec2 codec2raw
concat cri_pipe data daud dcstr dds_pipe derf dfa dfpwm dhav dirac dnxhd dpx_pipe dsf dsicin dss
dts dtshd dv dvbsub dvbtxt dxa ea ea_cdata eac3 epaf evc exr_pipe f32be f32le f64be f64le
ffmetadata film_cpk filmstrip fits flac flic flv frm fsb fwse g722 g723_1 g726 g726le g728 g729
gdv gem_pipe genh gif gif_pipe gsm gxf h261 h263 h264 hca hcom hdr_pipe hevc hls hnm hxvs iamf ico
idcin idf iff ifv ilbc image2 image2pipe ingenient ipmovie ipu ircam iss iv8 ivf ivr j2k_pipe
jacosub jpeg_pipe jpegls_pipe jpegxl_anim jpegxl_pipe jpegxs_pipe jv kux kvag laf lavfi lc3
live_flv lmlm4 loas lrc luodat lvf lxf m4v matroska,webm mca mcc mgsts microdvd mjpeg mjpeg_2000
mlp mlv mm mmf mods moflex mov,mp4,m4a,3gp,3g2,mj2 mp3 mpc mpc8 mpeg mpegts mpegtsraw mpegvideo
mpjpeg mpl2 mpsub msf msnwctcp msp mtaf mtv mulaw musx mv mvi mxf mxg nc nistsphere nsp nsv nut
nuv obu ogg oma osq paf pam_pipe pbm_pipe pcx_pipe pdv pfm_pipe pgm_pipe pgmyuv_pipe pgx_pipe
phm_pipe photocd_pipe pictor_pipe pjs pmp png_pipe pp_bnk ppm_pipe psd_pipe psxstr pva pvf qcp
qdraw_pipe qoa qoi_pipe r3d rawvideo rcwt realtext redspark rka rl2 rm roq rpl rsd rso rtp rtsp
s16be s16le s24be s24le s32be s32le s337m s8 sami sap sbc sbg scc scd sdns sdp sdr2 sds sdx ser
sga sgi_pipe shn siff simbiosis_imx sln smjpeg smk smush sol sox spdif srt stl subviewer
subviewer1 sunrast_pipe sup svag svg_pipe svs swf tak tedcaptions thp tiertexseq tiff_pipe tmv
truehd tta tty txd ty u16be u16le u24be u24le u32be u32le u8 usm v210 v210x vag vbn_pipe vc1
vc1test vidc video4linux2,v4l2 vividas vivo vmd vobsub voc vpk vplayer vqf vvc w64 wady wav wavarc
wc3movie webm_dash_manifest webp_pipe webvtt wsaud wsd wsvqa wtv wv wve xa xbin xbm_pipe xmd xmv
xpm_pipe xvag xwd_pipe xwma yop yuv4mpegpipe
```

## Muxers

**Formats (182 registrations)**

```text
3g2 3gp a64 ac3 ac4 adts adx aea aiff alaw alp amr amv apm apng aptx aptx_hd apv argo_asf argo_cvg
asf asf_stream ass ast au avi avif avm2 avs2 avs3 bit caf cavsvideo codec2 codec2raw crc dash data
daud dfpwm dirac dnxhd dts dv dvd eac3 evc f32be f32le f4v f64be f64le ffmetadata fifo film_cpk
filmstrip fits flac flv framecrc framehash framemd5 g722 g723_1 g726 g726le gif gsm gxf h261 h263
h264 hash hds hevc hls iamf ico ilbc image2 image2pipe ipod ircam ismv ivf jacosub kvag latm lc3
lrc m4v matroska mcc md5 microdvd mjpeg mkvtimestamp_v2 mlp mmf mov mp2 mp3 mp4 mpeg mpeg1video
mpeg2video mpegts mpjpeg mulaw mxf mxf_d10 mxf_opatom null nut obu oga ogg ogv oma opus psp
rawvideo rcwt rm roq rso rtp rtp_mpegts rtsp s16be s16le s24be s24le s32be s32le s8 sap sbc scc
segment smjpeg smoothstreaming sox spdif spx srt stream_segment,ssegment streamhash sup svcd swf
tee truehd tta ttml u16be u16le u24be u24le u32be u32le u8 uncodedframecrc vc1 vc1test vcd vidc
video4linux2,v4l2 vob voc vvc w64 wav webm webm_chunk webm_dash_manifest webp webvtt wsaud wtv wv
yuv4mpegpipe
```
