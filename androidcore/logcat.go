package main

/*
#include <stdlib.h>
void alog(int level, const char *msg);
*/
import "C"

import (
	"unsafe"

	"github.com/sirupsen/logrus"
)

// logrusWriter 把 mihomo（用 logrus）的日志转发到 logcat。
// 进程内运行时 stdout 不可见，不转发就完全看不到内核在干什么。
type logrusWriter struct{}

func (logrusWriter) Write(p []byte) (int, error) {
	cs := C.CString(string(p))
	defer C.free(unsafe.Pointer(cs))
	C.alog(0, cs)
	return len(p), nil
}

func init() {
	logrus.SetOutput(logrusWriter{})
}
