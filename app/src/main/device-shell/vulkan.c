// Device Shell host ABI 1: one bounded compute job per disposable worker process.
#include <vulkan/vulkan.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#define CHECK(expr) do { VkResult res=(expr); if(res!=VK_SUCCESS){fprintf(stderr,"%s: Vulkan status %d\n",#expr,res);return 70;} } while(0)
int main(int argc,char **argv){
    if(argc<3 || strcmp(argv[1],"v1"))return 64;
    int info=!strcmp(argv[2],"info");
    if(info?argc!=3:(argc!=5 || strcmp(argv[2],"dispatch")))return 64;
    VkInstance instance;
    VkInstanceCreateInfo ici={.sType=VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    VkResult initialized=vkCreateInstance(&ici,NULL,&instance);
    if(initialized!=VK_SUCCESS){fprintf(stderr,"Vulkan compute unavailable: cannot initialize the device driver (%d)\n",initialized);return 69;}
    uint32_t count=0;CHECK(vkEnumeratePhysicalDevices(instance,&count,NULL));
    if(count>32)return 70;
    VkPhysicalDevice devices[32],gpu=VK_NULL_HANDLE;
    if(count)CHECK(vkEnumeratePhysicalDevices(instance,&count,devices));
    VkPhysicalDeviceProperties props;
    uint32_t family=0;
    for(uint32_t i=0;i<count && !gpu;i++){
        vkGetPhysicalDeviceProperties(devices[i],&props);
        if(props.deviceType!=VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU && props.deviceType!=VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU)continue;
        uint32_t n=0;vkGetPhysicalDeviceQueueFamilyProperties(devices[i],&n,NULL);
        VkQueueFamilyProperties queues[64];if(n>64)continue;
        vkGetPhysicalDeviceQueueFamilyProperties(devices[i],&n,queues);
        for(uint32_t j=0;j<n;j++)if(queues[j].queueCount && (queues[j].queueFlags&VK_QUEUE_COMPUTE_BIT)){
            gpu=devices[i];family=j;break;
        }
    }
    if(!gpu){fputs("No physical Vulkan compute GPU available\n",stderr);return 69;}
    printf("%s · Vulkan %u.%u · vendor %04x device %04x · compute queue %u\n",props.deviceName,
        VK_VERSION_MAJOR(props.apiVersion),VK_VERSION_MINOR(props.apiVersion),props.vendorID,props.deviceID,family);
    if(info){vkDestroyInstance(instance,NULL);return 0;}
    char *end;long n=strtol(argv[4],&end,10);
    if(*end || n<64 || n>65536 || n%64)return 64;
    FILE *fp=fopen(argv[3],"rb");
    uint32_t spirv[4096];
    if(!fp){perror("registered kernel");return 66;}
    size_t bytes=fread(spirv,1,sizeof spirv,fp);int extra=fgetc(fp);fclose(fp);
    if(extra!=EOF || bytes<20 || bytes%4 || spirv[0]!=0x07230203)return 65;
    float priority=1;
    VkDeviceQueueCreateInfo qi={.sType=VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,.queueFamilyIndex=family,.queueCount=1,.pQueuePriorities=&priority};
    VkDeviceCreateInfo di={.sType=VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,.queueCreateInfoCount=1,.pQueueCreateInfos=&qi};
    VkDevice dev;CHECK(vkCreateDevice(gpu,&di,NULL,&dev));
    VkQueue queue;vkGetDeviceQueue(dev,family,0,&queue);
    VkBufferCreateInfo bi={.sType=VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,.size=n*16,.usage=VK_BUFFER_USAGE_STORAGE_BUFFER_BIT};
    VkBuffer buf;CHECK(vkCreateBuffer(dev,&bi,NULL,&buf));
    VkMemoryRequirements req;vkGetBufferMemoryRequirements(dev,buf,&req);
    VkPhysicalDeviceMemoryProperties mem;vkGetPhysicalDeviceMemoryProperties(gpu,&mem);
    uint32_t m=0;VkMemoryPropertyFlags needed=VK_MEMORY_PROPERTY_HOST_COHERENT_BIT|VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT;
    while(m<mem.memoryTypeCount && (!(req.memoryTypeBits&(1u<<m)) || (mem.memoryTypes[m].propertyFlags&needed)!=needed))m++;
    if(m==mem.memoryTypeCount){fputs("No coherent host-visible GPU buffer memory\n",stderr);return 69;}
    VkMemoryAllocateInfo ai={.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,.allocationSize=req.size,.memoryTypeIndex=m};
    VkDeviceMemory memory;CHECK(vkAllocateMemory(dev,&ai,NULL,&memory));CHECK(vkBindBufferMemory(dev,buf,memory,0));
    uint32_t *v;CHECK(vkMapMemory(dev,memory,0,VK_WHOLE_SIZE,0,(void**)&v));
    for(long i=0;i<n;i++){v[4*i]=7*i+1;v[4*i+1]=3*i+2;v[4*i+2]=0;}
    VkDescriptorSetLayoutBinding binding={.binding=0,.descriptorType=VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,.descriptorCount=1,.stageFlags=VK_SHADER_STAGE_COMPUTE_BIT};
    VkDescriptorSetLayoutCreateInfo li={.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,.bindingCount=1,.pBindings=&binding};
    VkDescriptorSetLayout layout;CHECK(vkCreateDescriptorSetLayout(dev,&li,NULL,&layout));
    VkPipelineLayoutCreateInfo pli={.sType=VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,.setLayoutCount=1,.pSetLayouts=&layout};
    VkPipelineLayout pl;CHECK(vkCreatePipelineLayout(dev,&pli,NULL,&pl));
    VkShaderModuleCreateInfo si={.sType=VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,.codeSize=bytes,.pCode=spirv};
    VkShaderModule shader;CHECK(vkCreateShaderModule(dev,&si,NULL,&shader));
    VkComputePipelineCreateInfo ci={.sType=VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,.layout=pl,
        .stage={.sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,.stage=VK_SHADER_STAGE_COMPUTE_BIT,.module=shader,.pName="main"}};
    VkPipeline pipeline;CHECK(vkCreateComputePipelines(dev,VK_NULL_HANDLE,1,&ci,NULL,&pipeline));
    VkDescriptorPoolSize ps={VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,1};
    VkDescriptorPoolCreateInfo pi={.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,.maxSets=1,.poolSizeCount=1,.pPoolSizes=&ps};
    VkDescriptorPool pool;CHECK(vkCreateDescriptorPool(dev,&pi,NULL,&pool));
    VkDescriptorSetAllocateInfo sai={.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,.descriptorPool=pool,.descriptorSetCount=1,.pSetLayouts=&layout};
    VkDescriptorSet set;CHECK(vkAllocateDescriptorSets(dev,&sai,&set));
    VkDescriptorBufferInfo db={buf,0,bi.size};
    VkWriteDescriptorSet write={.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,.dstSet=set,.descriptorCount=1,.descriptorType=VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,.pBufferInfo=&db};
    vkUpdateDescriptorSets(dev,1,&write,0,NULL);
    VkCommandPoolCreateInfo pci={.sType=VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,.queueFamilyIndex=family};
    VkCommandPool commands;CHECK(vkCreateCommandPool(dev,&pci,NULL,&commands));
    VkCommandBufferAllocateInfo cai={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,.commandPool=commands,.level=VK_COMMAND_BUFFER_LEVEL_PRIMARY,.commandBufferCount=1};
    VkCommandBuffer cmd;CHECK(vkAllocateCommandBuffers(dev,&cai,&cmd));
    VkCommandBufferBeginInfo begin={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};CHECK(vkBeginCommandBuffer(cmd,&begin));
    vkCmdBindPipeline(cmd,VK_PIPELINE_BIND_POINT_COMPUTE,pipeline);
    vkCmdBindDescriptorSets(cmd,VK_PIPELINE_BIND_POINT_COMPUTE,pl,0,1,&set,0,NULL);
    vkCmdDispatch(cmd,n/64,1,1);
    VkMemoryBarrier barrier={.sType=VK_STRUCTURE_TYPE_MEMORY_BARRIER,.srcAccessMask=VK_ACCESS_SHADER_WRITE_BIT,.dstAccessMask=VK_ACCESS_HOST_READ_BIT};
    vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,VK_PIPELINE_STAGE_HOST_BIT,0,1,&barrier,0,NULL,0,NULL);
    CHECK(vkEndCommandBuffer(cmd));
    VkSubmitInfo submit={.sType=VK_STRUCTURE_TYPE_SUBMIT_INFO,.commandBufferCount=1,.pCommandBuffers=&cmd};
    VkFenceCreateInfo fi={.sType=VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};VkFence fence;CHECK(vkCreateFence(dev,&fi,NULL,&fence));
    CHECK(vkQueueSubmit(queue,1,&submit,fence));CHECK(vkWaitForFences(dev,1,&fence,VK_TRUE,3000000000ull));
    for(long i=0;i<n;i++)if(v[4*i+2]!=((uint32_t)(7*i+1)+(uint32_t)(3*i+2))){fprintf(stderr,"GPU mismatch at %ld\n",i);return 65;}
    printf("%ld vector sums matched the CPU reference\n",n);
    vkDestroyFence(dev,fence,NULL);vkDestroyCommandPool(dev,commands,NULL);vkDestroyDescriptorPool(dev,pool,NULL);
    vkDestroyPipeline(dev,pipeline,NULL);vkDestroyShaderModule(dev,shader,NULL);vkDestroyPipelineLayout(dev,pl,NULL);
    vkDestroyDescriptorSetLayout(dev,layout,NULL);vkUnmapMemory(dev,memory);vkDestroyBuffer(dev,buf,NULL);
    vkFreeMemory(dev,memory,NULL);vkDestroyDevice(dev,NULL);vkDestroyInstance(instance,NULL);
    return 0;
}
