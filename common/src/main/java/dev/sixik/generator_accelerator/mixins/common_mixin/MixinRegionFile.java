package dev.sixik.generator_accelerator.mixins.common_mixin;

import net.minecraft.world.level.chunk.storage.RegionFile;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;

@Mixin(RegionFile.class)
public abstract class MixinRegionFile {

    @Shadow
    @Final
    private FileChannel file;

    @Unique
    private MappedByteBuffer bts$mmapBuffer;

    @Unique
    private long bts$mmapCapacity;

    /**
     * Динамическое расширение виртуальной разметки памяти при заполнении файла.
     * Задаёт шаг расширения в 4 МБ для предотвращения частых ре-маппингов.
     */
    @Unique
    private void bts$ensureMappedCapacity(long requiredSize) throws IOException {
        if (this.bts$mmapBuffer == null || requiredSize > this.bts$mmapCapacity) {
            this.bts$unmap();


            long newCapacity = ((requiredSize + (4 * 1024 * 1024) - 1) / (4 * 1024 * 1024)) * (4 * 1024 * 1024);
            this.bts$mmapCapacity = newCapacity;
            this.bts$mmapBuffer = this.file.map(FileChannel.MapMode.READ_WRITE, 0, newCapacity);
        }
    }

    /**
     * Освобождение системных ресурсов и снятие блокировок файла (особенно критично для Windows).
     */
    @Unique
    private void bts$unmap() {
        if (this.bts$mmapBuffer == null) return;
        try {

            java.lang.reflect.Field theUnsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) theUnsafe.get(null);
            unsafe.invokeCleaner(this.bts$mmapBuffer);
        } catch (Throwable ignored) {
        } finally {
            this.bts$mmapBuffer = null;
        }
    }

    /**
     * Перехватываем вызовы чтения FileChannel и читаем напрямую из памяти!
     */
    @Redirect(
            method = "*",
            at = @At(value = "INVOKE", target = "Ljava/nio/channels/FileChannel;read(Ljava/nio/ByteBuffer;J)I")
    )
    private int redirectRead(FileChannel channel, ByteBuffer dst, long position) throws IOException {
        this.bts$ensureMappedCapacity(position + dst.remaining());


        ByteBuffer slice = this.bts$mmapBuffer.duplicate();
        slice.position((int) position);
        slice.limit((int) (position + dst.remaining()));

        int bytesToRead = dst.remaining();
        dst.put(slice);
        return bytesToRead;
    }

    /**
     * Перехватываем вызовы записи FileChannel и пишем напрямую в память!
     */
    @Redirect(
            method = "*",
            at = @At(value = "INVOKE", target = "Ljava/nio/channels/FileChannel;write(Ljava/nio/ByteBuffer;J)I")
    )
    private int redirectWrite(FileChannel channel, ByteBuffer src, long position) throws IOException {
        int bytesToWrite = src.remaining();
        this.bts$ensureMappedCapacity(position + bytesToWrite);

        ByteBuffer slice = this.bts$mmapBuffer.duplicate();
        slice.position((int) position);
        slice.put(src);
        return bytesToWrite;
    }

    /**
     * При закрытии файла региона корректно отпускаем MappedByteBuffer.
     */
    @Inject(method = "close", at = @At("HEAD"))
    private void onClose(CallbackInfo ci) {
        this.bts$unmap();
    }
}