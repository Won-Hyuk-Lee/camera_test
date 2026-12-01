package com.example.camera2study.util

internal enum class SegmentVerification(val problem: String?) {
    VERIFIED(null),
    EMPTY("저장 파일이 0바이트입니다"),
    MISSING("저장 파일을 찾을 수 없습니다"),
    UNKNOWN("저장 파일의 크기를 확인할 수 없습니다");

    companion object {
        fun fromSize(bytes: Long?): SegmentVerification = when {
            bytes == null || bytes < 0 -> UNKNOWN
            bytes == 0L -> EMPTY
            else -> VERIFIED
        }
    }
}
