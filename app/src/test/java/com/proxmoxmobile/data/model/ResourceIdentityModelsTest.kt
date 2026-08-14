package com.proxmoxmobile.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ResourceIdentityModelsTest {
    @Test
    fun identities_keepResourceKindsAndAddressingFieldsTyped() {
        assertEquals(
            GuestIdentity(GuestType.Qemu, "pve-a", 100),
            GuestIdentity(type = GuestType.Qemu, node = "pve-a", vmid = 100)
        )
        assertEquals(
            StorageVolumeIdentity("local", "images/100/vm-100-disk-0.qcow2"),
            StorageVolumeIdentity(
                storage = "local",
                volume = "images/100/vm-100-disk-0.qcow2"
            )
        )
        assertEquals(
            BackupVolumeIdentity("backup", "vzdump-qemu-100-2026_08_14-12_00_00.vma.zst"),
            BackupVolumeIdentity(
                storage = "backup",
                volume = "vzdump-qemu-100-2026_08_14-12_00_00.vma.zst"
            )
        )
        assertEquals(
            TaskReference("pve-a", "UPID:pve-a:1:2:3:qmstart:100:user@pam:"),
            TaskReference(
                node = "pve-a",
                upid = "UPID:pve-a:1:2:3:qmstart:100:user@pam:"
            )
        )
    }
}
