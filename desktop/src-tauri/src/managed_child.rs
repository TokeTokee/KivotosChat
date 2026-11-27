use std::process::{Child, Command};
use std::io;

pub(crate) struct ManagedChild {
    child: Child,
    #[cfg(windows)]
    _job: std::os::windows::io::OwnedHandle,
}
impl ManagedChild {
    pub(crate) fn spawn(command: &mut Command) -> io::Result<Self> {
        #[cfg(windows)]
        {
            use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle};
            use windows_sys::Win32::System::JobObjects::*;
            let raw = unsafe { CreateJobObjectW(std::ptr::null(), std::ptr::null()) };
            if raw.is_null() { return Err(io::Error::last_os_error()); }
            let job = unsafe { OwnedHandle::from_raw_handle(raw) };
            let mut limits: JOBOBJECT_EXTENDED_LIMIT_INFORMATION = Default::default();
            limits.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
            if unsafe { SetInformationJobObject(raw, JobObjectExtendedLimitInformation,
                (&limits as *const JOBOBJECT_EXTENDED_LIMIT_INFORMATION).cast(),
                std::mem::size_of_val(&limits) as u32) } == 0 { return Err(io::Error::last_os_error()); }
            let mut child = command.spawn()?;
            if unsafe { AssignProcessToJobObject(raw, child.as_raw_handle()) } == 0 {
                let error = io::Error::last_os_error();
                let _ = child.kill();
                let _ = child.wait();
                return Err(error);
            }
            Ok(Self { child, _job: job })
        }
        #[cfg(not(windows))]
        { Ok(Self { child: command.spawn()? }) }
    }
    pub(crate) fn try_wait(&mut self) -> io::Result<Option<std::process::ExitStatus>> {
        self.child.try_wait()
    }
}
impl Drop for ManagedChild {
    fn drop(&mut self) {
        // The job handle also terminates descendants after the direct child has exited.
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

#[cfg(all(test,windows))]
mod tests {
    use super::*;
    use std::{os::windows::{io::{AsHandle,AsRawHandle},process::CommandExt},process::Stdio};
    use windows_sys::Win32::{Foundation::WAIT_OBJECT_0,System::{JobObjects::IsProcessInJob,Threading::WaitForSingleObject}};

    #[test]
    fn owned_helper_is_in_its_job_and_exits_when_released() {
        let mut command=Command::new("ping.exe");
        command.args(["-t","127.0.0.1"]).creation_flags(0x08000000)
            .stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
        let helper=ManagedChild::spawn(&mut command).unwrap();
        let handle=helper.child.as_handle().try_clone_to_owned().unwrap();
        let mut member=0;
        assert_ne!(unsafe{IsProcessInJob(handle.as_raw_handle(),helper._job.as_raw_handle(),&mut member)},0);
        assert_ne!(member,0);
        drop(helper);
        assert_eq!(unsafe{WaitForSingleObject(handle.as_raw_handle(),3000)},WAIT_OBJECT_0);
    }
}
