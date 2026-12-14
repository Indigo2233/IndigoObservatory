use ash::prelude::VkResult;
use ash::vk;
use jni::JNIEnv;
use jni::objects::JIntArray;
use std::io::Cursor;
use std::sync::atomic::{AtomicBool, Ordering};

const MAX_WIDTH: usize = 2048;
const ROWS_PER_CHUNK: usize = 128;
const SHADER_BYTES: &[u8] = include_bytes!("bayer.spv");

#[repr(C)]
#[derive(Clone, Copy, Default)]
struct Geometry {
    width: i32,
    height: i32,
    top: i32,
    input_top: i32,
    rows: i32,
    recipe: i32,
}

#[derive(Default)]
struct Buffer {
    buffer: vk::Buffer,
    memory: vk::DeviceMemory,
    mapped: usize,
}

pub struct VulkanBayer {
    entry: Option<ash::Entry>,
    instance: Option<ash::Instance>,
    physical: vk::PhysicalDevice,
    queue_family: u32,
    device: Option<ash::Device>,
    queue: vk::Queue,
    descriptor_layout: vk::DescriptorSetLayout,
    pipeline_layout: vk::PipelineLayout,
    shader: vk::ShaderModule,
    pipeline: vk::Pipeline,
    descriptor_pool: vk::DescriptorPool,
    descriptor_set: vk::DescriptorSet,
    command_pool: vk::CommandPool,
    command_buffer: vk::CommandBuffer,
    fence: vk::Fence,
    input: Buffer,
    output: Buffer,
}

impl VulkanBayer {
    pub fn create() -> Result<Self, String> {
        // SAFETY: dynamically loading the platform Vulkan loader has no aliasing preconditions.
        let entry = unsafe { ash::Entry::load() }.map_err(|error| error.to_string())?;
        let mut value = Self {
            entry: Some(entry),
            instance: None,
            physical: vk::PhysicalDevice::null(),
            queue_family: 0,
            device: None,
            queue: vk::Queue::null(),
            descriptor_layout: vk::DescriptorSetLayout::null(),
            pipeline_layout: vk::PipelineLayout::null(),
            shader: vk::ShaderModule::null(),
            pipeline: vk::Pipeline::null(),
            descriptor_pool: vk::DescriptorPool::null(),
            descriptor_set: vk::DescriptorSet::null(),
            command_pool: vk::CommandPool::null(),
            command_buffer: vk::CommandBuffer::null(),
            fence: vk::Fence::null(),
            input: Buffer::default(),
            output: Buffer::default(),
        };
        // SAFETY: all initialized handles are owned by `value` and are destroyed by its Drop.
        unsafe { value.init()? };
        Ok(value)
    }

    pub fn device_name(&self) -> Option<String> {
        let instance = self.instance.as_ref()?;
        // SAFETY: `physical` was returned by this instance and remains valid while it exists.
        let properties = unsafe { instance.get_physical_device_properties(self.physical) };
        let bytes = properties
            .device_name
            .iter()
            .take_while(|value| **value != 0)
            .map(|value| *value as u8)
            .collect::<Vec<_>>();
        Some(String::from_utf8_lossy(&bytes).into_owned())
    }

    #[allow(clippy::too_many_arguments)]
    pub fn render(
        &mut self,
        env: &JNIEnv<'_>,
        raw: &JIntArray<'_>,
        output: &JIntArray<'_>,
        width: i32,
        height: i32,
        recipe: i32,
        cancelled: &AtomicBool,
    ) -> bool {
        let Ok(width) = usize::try_from(width) else {
            return false;
        };
        let Ok(height) = usize::try_from(height) else {
            return false;
        };
        if !(1..=MAX_WIDTH).contains(&width)
            || !(1..=MAX_WIDTH).contains(&height)
            || !(0..=7).contains(&recipe)
        {
            return false;
        }
        let expected = match width.checked_mul(height) {
            Some(value) => value,
            None => return false,
        };
        let raw_length = match env.get_array_length(raw) {
            Ok(value) => value.max(0) as usize,
            Err(_) => return false,
        };
        let output_length = match env.get_array_length(output) {
            Ok(value) => value.max(0) as usize,
            Err(_) => return false,
        };
        if raw_length < expected
            || output_length < expected
            || !matches!(env.is_same_object(raw, output), Ok(false))
        {
            return false;
        }
        let device = match self.device.as_ref() {
            Some(value) => value,
            None => return false,
        };

        let mut top = 0usize;
        while top < height {
            if cancelled.load(Ordering::Relaxed) {
                return false;
            }
            let rows = ROWS_PER_CHUNK.min(height - top);
            let input_top = top.saturating_sub(1);
            let input_end = (top + rows + 1).min(height);
            let input_pixels = match width.checked_mul(input_end - input_top) {
                Some(value) => value,
                None => return false,
            };
            // SAFETY: this handle owns the mapped input allocation and Kotlin serializes render calls.
            let mapped_input = unsafe {
                std::slice::from_raw_parts_mut(
                    self.input.mapped as *mut jni::sys::jint,
                    input_pixels,
                )
            };
            if env
                .get_int_array_region(raw, (input_top * width) as jni::sys::jsize, mapped_input)
                .is_err()
            {
                return false;
            }
            let geometry = Geometry {
                width: width as i32,
                height: height as i32,
                top: top as i32,
                input_top: input_top as i32,
                rows: rows as i32,
                recipe,
            };
            if submit(device, self, geometry).is_err() {
                return false;
            }
            // SAFETY: this handle owns the mapped output allocation and Kotlin serializes render calls.
            let mapped_output = unsafe {
                std::slice::from_raw_parts(
                    self.output.mapped as *const jni::sys::jint,
                    rows * width,
                )
            };
            if env
                .set_int_array_region(output, (top * width) as jni::sys::jsize, mapped_output)
                .is_err()
            {
                return false;
            }
            top += rows;
        }
        true
    }

    unsafe fn init(&mut self) -> Result<(), String> {
        let entry = self.entry.as_ref().ok_or("Vulkan loader missing")?;
        let application_name = c"Indigo Observatory";
        let application = vk::ApplicationInfo::default()
            .application_name(application_name)
            .application_version(vk::make_api_version(0, 1, 0, 0))
            .api_version(vk::make_api_version(0, 1, 0, 0));
        let instance_info = vk::InstanceCreateInfo::default().application_info(&application);
        // SAFETY: the create info references stack values valid for this call.
        let instance = unsafe { entry.create_instance(&instance_info, None) }
            .map_err(|error| error.to_string())?;
        self.instance = Some(instance.clone());
        // SAFETY: the instance was just created and is owned by this object.
        unsafe { self.select_compute_device() }?;

        let queue_priorities = [1.0_f32];
        let queue_info = [vk::DeviceQueueCreateInfo::default()
            .queue_family_index(self.queue_family)
            .queue_priorities(&queue_priorities)];
        let device_info = vk::DeviceCreateInfo::default().queue_create_infos(&queue_info);
        // SAFETY: the queue creation data and parent instance are valid.
        let device = unsafe {
            instance
                .create_device(self.physical, &device_info, None)
                .map_err(|error| error.to_string())?
        };
        self.queue = unsafe { device.get_device_queue(self.queue_family, 0) };
        self.device = Some(device);
        // SAFETY: the device and instance are initialized and exclusively owned by this object.
        unsafe { self.create_buffers() }?;
        // SAFETY: buffer and device handles are initialized.
        unsafe { self.create_pipeline() }?;
        // SAFETY: the selected queue family and device are initialized.
        unsafe { self.create_commands() }
    }

    unsafe fn select_compute_device(&mut self) -> Result<(), String> {
        let instance = self.instance.as_ref().ok_or("Vulkan instance missing")?;
        // SAFETY: the instance is valid for the duration of this call.
        let devices =
            unsafe { instance.enumerate_physical_devices() }.map_err(|error| error.to_string())?;
        for physical in devices {
            // SAFETY: `physical` belongs to this instance.
            let families =
                unsafe { instance.get_physical_device_queue_family_properties(physical) };
            for (index, family) in families.iter().enumerate() {
                if family.queue_count > 0 && family.queue_flags.contains(vk::QueueFlags::COMPUTE) {
                    self.physical = physical;
                    self.queue_family = index as u32;
                    return Ok(());
                }
            }
        }
        Err("no Vulkan compute queue".to_string())
    }

    unsafe fn create_buffers(&mut self) -> Result<(), String> {
        let input_size = (MAX_WIDTH * (ROWS_PER_CHUNK + 2) * size_of::<i32>()) as u64;
        let output_size = (MAX_WIDTH * ROWS_PER_CHUNK * size_of::<i32>()) as u64;
        // SAFETY: the Vulkan device and physical device are valid for this object.
        self.input =
            unsafe { self.create_buffer(input_size, vk::MemoryPropertyFlags::DEVICE_LOCAL) }?;
        // SAFETY: the Vulkan device and physical device are valid for this object.
        self.output =
            unsafe { self.create_buffer(output_size, vk::MemoryPropertyFlags::HOST_CACHED) }?;
        Ok(())
    }

    unsafe fn create_buffer(
        &self,
        size: vk::DeviceSize,
        preferred: vk::MemoryPropertyFlags,
    ) -> Result<Buffer, String> {
        let instance = self.instance.as_ref().ok_or("Vulkan instance missing")?;
        let device = self.device.as_ref().ok_or("Vulkan device missing")?;
        let info = vk::BufferCreateInfo::default()
            .size(size)
            .usage(vk::BufferUsageFlags::STORAGE_BUFFER)
            .sharing_mode(vk::SharingMode::EXCLUSIVE);
        // SAFETY: the device and create info are valid.
        let buffer =
            unsafe { device.create_buffer(&info, None) }.map_err(|error| error.to_string())?;
        let mut value = Buffer {
            buffer,
            ..Buffer::default()
        };
        // SAFETY: `buffer` belongs to the device.
        let requirements = unsafe { device.get_buffer_memory_requirements(buffer) };
        // SAFETY: the physical device belongs to the instance.
        let memory = unsafe { instance.get_physical_device_memory_properties(self.physical) };
        let required =
            vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT;
        let Some(memory_type) =
            choose_memory_type(&memory, requirements.memory_type_bits, required, preferred)
        else {
            // SAFETY: this buffer was created above and has no backing allocation.
            unsafe { device.destroy_buffer(buffer, None) };
            return Err("no coherent Vulkan storage memory".to_string());
        };
        let allocation = vk::MemoryAllocateInfo::default()
            .allocation_size(requirements.size)
            .memory_type_index(memory_type);
        // SAFETY: allocation parameters were derived from this device and buffer.
        value.memory = match unsafe { device.allocate_memory(&allocation, None) } {
            Ok(memory) => memory,
            Err(error) => {
                // SAFETY: this buffer was created above and has no backing allocation.
                unsafe { device.destroy_buffer(buffer, None) };
                return Err(error.to_string());
            }
        };
        // SAFETY: the memory satisfies the buffer requirements and is not otherwise bound.
        if let Err(error) = unsafe { device.bind_buffer_memory(buffer, value.memory, 0) } {
            // SAFETY: both handles were created above and failure makes them unreachable.
            unsafe {
                device.free_memory(value.memory, None);
                device.destroy_buffer(buffer, None);
            }
            return Err(error.to_string());
        }
        // SAFETY: the allocation was created for host mapping and is large enough.
        let mapped = match unsafe {
            device.map_memory(value.memory, 0, size, vk::MemoryMapFlags::empty())
        } {
            Ok(mapped) => mapped,
            Err(error) => {
                // SAFETY: both handles were created above and failure makes them unreachable.
                unsafe {
                    device.free_memory(value.memory, None);
                    device.destroy_buffer(buffer, None);
                }
                return Err(error.to_string());
            }
        };
        value.mapped = mapped as usize;
        Ok(value)
    }

    unsafe fn create_pipeline(&mut self) -> Result<(), String> {
        let device = self.device.as_ref().ok_or("Vulkan device missing")?;
        let bindings = [
            vk::DescriptorSetLayoutBinding::default()
                .binding(0)
                .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                .descriptor_count(1)
                .stage_flags(vk::ShaderStageFlags::COMPUTE),
            vk::DescriptorSetLayoutBinding::default()
                .binding(1)
                .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                .descriptor_count(1)
                .stage_flags(vk::ShaderStageFlags::COMPUTE),
        ];
        let descriptor_info = vk::DescriptorSetLayoutCreateInfo::default().bindings(&bindings);
        // SAFETY: binding definitions are valid for this device.
        self.descriptor_layout =
            unsafe { device.create_descriptor_set_layout(&descriptor_info, None) }
                .map_err(|error| error.to_string())?;
        let push_range = [vk::PushConstantRange::default()
            .stage_flags(vk::ShaderStageFlags::COMPUTE)
            .offset(0)
            .size(size_of::<Geometry>() as u32)];
        let layout_info = vk::PipelineLayoutCreateInfo::default()
            .set_layouts(std::slice::from_ref(&self.descriptor_layout))
            .push_constant_ranges(&push_range);
        // SAFETY: descriptor layout and push range are valid.
        self.pipeline_layout = unsafe { device.create_pipeline_layout(&layout_info, None) }
            .map_err(|error| error.to_string())?;
        let mut code = Vec::new();
        // SAFETY: the embedded shader is a complete little-endian SPIR-V module.
        code.extend(
            ash::util::read_spv(&mut Cursor::new(SHADER_BYTES))
                .map_err(|error| error.to_string())?,
        );
        let shader_info = vk::ShaderModuleCreateInfo::default().code(&code);
        // SAFETY: the SPIR-V byte length is divisible by four and checked by ash.
        self.shader = unsafe { device.create_shader_module(&shader_info, None) }
            .map_err(|error| error.to_string())?;
        let entry = c"main";
        let stage = vk::PipelineShaderStageCreateInfo::default()
            .stage(vk::ShaderStageFlags::COMPUTE)
            .module(self.shader)
            .name(entry);
        let pipeline_info = vk::ComputePipelineCreateInfo::default()
            .stage(stage)
            .layout(self.pipeline_layout);
        // SAFETY: the pipeline uses valid shader and layout handles.
        let pipelines = match unsafe {
            device.create_compute_pipelines(vk::PipelineCache::null(), &[pipeline_info], None)
        } {
            Ok(pipelines) => pipelines,
            Err((partials, error)) => {
                // SAFETY: any partially created pipelines belong to this device.
                unsafe {
                    for pipeline in partials {
                        device.destroy_pipeline(pipeline, None);
                    }
                }
                return Err(error.to_string());
            }
        };
        self.pipeline = pipelines
            .first()
            .copied()
            .ok_or_else(|| "Vulkan returned no compute pipeline".to_string())?;

        let pool_size = [vk::DescriptorPoolSize::default()
            .ty(vk::DescriptorType::STORAGE_BUFFER)
            .descriptor_count(2)];
        let pool_info = vk::DescriptorPoolCreateInfo::default()
            .max_sets(1)
            .pool_sizes(&pool_size);
        // SAFETY: descriptor pool sizes are valid.
        self.descriptor_pool = unsafe { device.create_descriptor_pool(&pool_info, None) }
            .map_err(|error| error.to_string())?;
        let allocate = vk::DescriptorSetAllocateInfo::default()
            .descriptor_pool(self.descriptor_pool)
            .set_layouts(std::slice::from_ref(&self.descriptor_layout));
        // SAFETY: pool capacity and layout match this request.
        let sets = unsafe { device.allocate_descriptor_sets(&allocate) }
            .map_err(|error| error.to_string())?;
        self.descriptor_set = sets
            .first()
            .copied()
            .ok_or_else(|| "Vulkan returned no descriptor set".to_string())?;
        let buffer_infos = [
            vk::DescriptorBufferInfo::default()
                .buffer(self.input.buffer)
                .offset(0)
                .range(vk::WHOLE_SIZE),
            vk::DescriptorBufferInfo::default()
                .buffer(self.output.buffer)
                .offset(0)
                .range(vk::WHOLE_SIZE),
        ];
        let writes = [
            vk::WriteDescriptorSet::default()
                .dst_set(self.descriptor_set)
                .dst_binding(0)
                .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                .descriptor_count(1)
                .buffer_info(std::slice::from_ref(&buffer_infos[0])),
            vk::WriteDescriptorSet::default()
                .dst_set(self.descriptor_set)
                .dst_binding(1)
                .descriptor_type(vk::DescriptorType::STORAGE_BUFFER)
                .descriptor_count(1)
                .buffer_info(std::slice::from_ref(&buffer_infos[1])),
        ];
        // SAFETY: descriptors refer to live buffers owned by this object.
        unsafe { device.update_descriptor_sets(&writes, &[]) };
        Ok(())
    }

    unsafe fn create_commands(&mut self) -> Result<(), String> {
        let device = self.device.as_ref().ok_or("Vulkan device missing")?;
        let pool_info = vk::CommandPoolCreateInfo::default()
            .flags(vk::CommandPoolCreateFlags::RESET_COMMAND_BUFFER)
            .queue_family_index(self.queue_family);
        // SAFETY: the selected queue family supports command submission.
        self.command_pool = unsafe { device.create_command_pool(&pool_info, None) }
            .map_err(|error| error.to_string())?;
        let allocation = vk::CommandBufferAllocateInfo::default()
            .command_pool(self.command_pool)
            .level(vk::CommandBufferLevel::PRIMARY)
            .command_buffer_count(1);
        // SAFETY: the command pool has matching capacity.
        self.command_buffer = unsafe { device.allocate_command_buffers(&allocation) }
            .map_err(|error| error.to_string())?
            .first()
            .copied()
            .ok_or_else(|| "Vulkan returned no command buffer".to_string())?;
        let fence_info = vk::FenceCreateInfo::default();
        // SAFETY: no external handles are involved.
        self.fence =
            unsafe { device.create_fence(&fence_info, None) }.map_err(|error| error.to_string())?;
        Ok(())
    }
}

fn choose_memory_type(
    memory: &vk::PhysicalDeviceMemoryProperties,
    bits: u32,
    required: vk::MemoryPropertyFlags,
    preferred: vk::MemoryPropertyFlags,
) -> Option<u32> {
    for pass in 0..2 {
        for index in 0..memory.memory_type_count {
            let flags = memory.memory_types[index as usize].property_flags;
            let supported = bits & (1 << index) != 0;
            let has_required = flags.contains(required);
            let has_preferred = preferred.is_empty() || flags.contains(preferred);
            if supported && has_required && has_preferred == (pass == 0) {
                return Some(index);
            }
        }
    }
    None
}

fn submit(device: &ash::Device, state: &VulkanBayer, geometry: Geometry) -> VkResult<()> {
    // SAFETY: command buffer and fence are owned and reset after the previous wait completed.
    unsafe {
        device.reset_command_buffer(state.command_buffer, vk::CommandBufferResetFlags::empty())?;
        device.reset_fences(&[state.fence])?;
        let begin = vk::CommandBufferBeginInfo::default()
            .flags(vk::CommandBufferUsageFlags::ONE_TIME_SUBMIT);
        device.begin_command_buffer(state.command_buffer, &begin)?;
        let host_to_shader = vk::MemoryBarrier::default()
            .src_access_mask(vk::AccessFlags::HOST_WRITE)
            .dst_access_mask(vk::AccessFlags::SHADER_READ);
        device.cmd_pipeline_barrier(
            state.command_buffer,
            vk::PipelineStageFlags::HOST,
            vk::PipelineStageFlags::COMPUTE_SHADER,
            vk::DependencyFlags::empty(),
            &[host_to_shader],
            &[],
            &[],
        );
        device.cmd_bind_pipeline(
            state.command_buffer,
            vk::PipelineBindPoint::COMPUTE,
            state.pipeline,
        );
        device.cmd_bind_descriptor_sets(
            state.command_buffer,
            vk::PipelineBindPoint::COMPUTE,
            state.pipeline_layout,
            0,
            &[state.descriptor_set],
            &[],
        );
        let bytes = std::slice::from_raw_parts(
            &geometry as *const Geometry as *const u8,
            size_of::<Geometry>(),
        );
        device.cmd_push_constants(
            state.command_buffer,
            state.pipeline_layout,
            vk::ShaderStageFlags::COMPUTE,
            0,
            bytes,
        );
        device.cmd_dispatch(
            state.command_buffer,
            (geometry.width as u32).div_ceil(8),
            (geometry.rows as u32).div_ceil(8),
            1,
        );
        let barrier = vk::MemoryBarrier::default()
            .src_access_mask(vk::AccessFlags::SHADER_WRITE)
            .dst_access_mask(vk::AccessFlags::HOST_READ);
        device.cmd_pipeline_barrier(
            state.command_buffer,
            vk::PipelineStageFlags::COMPUTE_SHADER,
            vk::PipelineStageFlags::HOST,
            vk::DependencyFlags::empty(),
            &[barrier],
            &[],
            &[],
        );
        device.end_command_buffer(state.command_buffer)?;
        let command_buffers = [state.command_buffer];
        let submit = vk::SubmitInfo::default().command_buffers(&command_buffers);
        device.queue_submit(state.queue, &[submit], state.fence)?;
        device.wait_for_fences(&[state.fence], true, u64::MAX)
    }
}

impl Drop for VulkanBayer {
    fn drop(&mut self) {
        if let Some(device) = self.device.take() {
            // SAFETY: Drop has exclusive ownership and waits before destroying child handles.
            unsafe {
                let _ = device.device_wait_idle();
                for buffer in [&mut self.input, &mut self.output] {
                    if buffer.mapped != 0 {
                        device.unmap_memory(buffer.memory);
                        buffer.mapped = 0;
                    }
                    if buffer.buffer != vk::Buffer::null() {
                        device.destroy_buffer(buffer.buffer, None);
                        buffer.buffer = vk::Buffer::null();
                    }
                    if buffer.memory != vk::DeviceMemory::null() {
                        device.free_memory(buffer.memory, None);
                        buffer.memory = vk::DeviceMemory::null();
                    }
                }
                if self.fence != vk::Fence::null() {
                    device.destroy_fence(self.fence, None);
                }
                if self.command_pool != vk::CommandPool::null() {
                    device.destroy_command_pool(self.command_pool, None);
                }
                if self.descriptor_pool != vk::DescriptorPool::null() {
                    device.destroy_descriptor_pool(self.descriptor_pool, None);
                }
                if self.pipeline != vk::Pipeline::null() {
                    device.destroy_pipeline(self.pipeline, None);
                }
                if self.shader != vk::ShaderModule::null() {
                    device.destroy_shader_module(self.shader, None);
                }
                if self.pipeline_layout != vk::PipelineLayout::null() {
                    device.destroy_pipeline_layout(self.pipeline_layout, None);
                }
                if self.descriptor_layout != vk::DescriptorSetLayout::null() {
                    device.destroy_descriptor_set_layout(self.descriptor_layout, None);
                }
                device.destroy_device(None);
            }
        }
        if let Some(instance) = self.instance.take() {
            // SAFETY: the device was destroyed above and the instance owns no other handles.
            unsafe { instance.destroy_instance(None) };
        }
    }
}
