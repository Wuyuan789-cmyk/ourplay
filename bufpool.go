package main

import "sync"

// readBufPool 复用转发路径的 32KB 缓冲：relay 每条连接两个方向各需一块，
// 短连接密集时池化可明显降低 GC 压力。
var readBufPool = sync.Pool{
	New: func() any {
		return make([]byte, 32*1024)
	},
}

// getReadBuf 从池中取一块 32KB 缓冲。
// 池里归还的是 b[:0]（长度 0），这里必须恢复到满长：io.CopyBuffer 对空缓冲会 panic。
func getReadBuf() []byte {
	b := readBufPool.Get().([]byte)
	return b[:cap(b)]
}

// putReadBuf 归还缓冲到池中；容量不符的不收，避免池被小缓冲污染。
func putReadBuf(b []byte) {
	if cap(b) >= 32*1024 {
		readBufPool.Put(b[:0])
	}
}
