package main

import (
	"bytes"
	"encoding/binary"
	"image"
	_ "image/jpeg"
	_ "image/png"
)

// Only send raster images or an MP4 with a real video track to the private viewer.
// Never use a client-controlled filename or content type when serving media.
func feedbackMedia(b []byte, video bool) string {
	if video {
		if isFeedbackMP4(b) {
			return "video/mp4"
		}
		return ""
	}
	cfg, format, err := image.DecodeConfig(bytes.NewReader(b))
	if err != nil || cfg.Width <= 0 || cfg.Height <= 0 || cfg.Width > 6000 || cfg.Height > 6000 || int64(cfg.Width)*int64(cfg.Height) > 12_000_000 {
		return ""
	}
	if (format == "png" && !bytes.HasSuffix(b, []byte("IEND\xaeB\x60\x82"))) ||
		(format == "jpeg" && !bytes.HasSuffix(b, []byte{0xff, 0xd9})) || (format != "png" && format != "jpeg") {
		return ""
	}
	if _, _, err = image.Decode(bytes.NewReader(b)); err != nil {
		return ""
	}
	return "image/" + format
}

// A bounded walk over the MP4 container, with fixed nesting depth and no codec execution.
func feedbackBoxes(b []byte, visit func(string, []byte)) bool {
	for n := 0; len(b) > 0; n++ {
		if n >= 10000 || len(b) < 8 {
			return false
		}
		size := uint64(binary.BigEndian.Uint32(b))
		off := 8
		if size == 1 {
			if len(b) < 16 {
				return false
			}
			size = binary.BigEndian.Uint64(b[8:])
			off = 16
		}
		if size == 0 {
			size = uint64(len(b))
		}
		if size < uint64(off) || size > uint64(len(b)) {
			return false
		}
		visit(string(b[4:8]), b[off:size])
		b = b[size:]
	}
	return true
}
func feedbackBox(b []byte, kind string) []byte {
	var found []byte
	if !feedbackBoxes(b, func(k string, p []byte) {
		if k == kind {
			found = p
		}
	}) {
		return nil
	}
	return found
}
func isFeedbackMP4(b []byte) bool {
	if len(b) < 48 || string(b[4:8]) != "ftyp" {
		return false
	}
	ft := feedbackBox(b, "ftyp")
	if len(ft) < 8 {
		return false
	}
	switch string(ft[:4]) {
	case "isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "M4V ", "MSNV":
	default:
		return false
	}
	moov := feedbackBox(b, "moov")
	if len(feedbackBox(b, "mdat")) == 0 || len(feedbackBox(moov, "mvhd")) < 20 {
		return false
	}
	video := false
	ok := feedbackBoxes(moov, func(k string, p []byte) {
		if k != "trak" {
			return
		}
		mdia := feedbackBox(p, "mdia")
		handler := feedbackBox(mdia, "hdlr")
		if len(handler) < 12 || string(handler[8:12]) != "vide" {
			return
		}
		table := feedbackBox(feedbackBox(mdia, "minf"), "stbl")
		desc := feedbackBox(table, "stsd")
		if len(desc) < 44 || binary.BigEndian.Uint32(desc[4:]) < 1 {
			return
		}
		w, h := binary.BigEndian.Uint16(desc[40:]), binary.BigEndian.Uint16(desc[42:])
		if w == 0 || h == 0 || w > 8192 || h > 8192 {
			return
		}
		switch string(desc[12:16]) {
		case "avc1", "avc3", "hvc1", "hev1":
			video = true
		}
	})
	return ok && video
}
