package dev.ryuya.appisolationtools

/** A one-shot, explicitly confirmed reload; its exit trap always resumes zygote. */
internal object EngineActivationPlan {
    fun script(pid: Int): String {
        require(pid > 1)
        return """
            #!/system/bin/sh
            sleep 1
            trap 'setprop ctl.start zygote' EXIT
            setprop ctl.stop zygote || exit 1
            n=0
            while [ "${'$'}(getprop init.svc.zygote)" != stopped ]; do
              n=${'$'}((n+1)); [ "${'$'}n" -lt 50 ] || exit 2
              sleep 0.1
            done
            kill -TERM $pid || exit 3
            n=0
            while [ -d /proc/$pid ]; do
              n=${'$'}((n+1)); [ "${'$'}n" -lt 30 ] || exit 4
              sleep 0.1
            done
            setprop ctl.start zygote
        """.trimIndent() + "\n"
    }
}
