#import <Foundation/Foundation.h>
#import <CoreAudio/CoreAudio.h>
#import <CoreAudio/AudioHardwareTapping.h>
#import <CoreAudio/CATapDescription.h>
#include <math.h>
#include <unistd.h>

// 只接受外层从该模拟器 launchd 取得的白名单进程。输出统计值，不写入音频。
static const AudioObjectPropertyAddress address(AudioObjectPropertySelector field) {
    return (AudioObjectPropertyAddress){field, kAudioObjectPropertyScopeGlobal, kAudioObjectPropertyElementMain};
}
static OSStatus get(AudioObjectID obj, AudioObjectPropertySelector field, UInt32 qn, const void *q, UInt32 n, void *value) {
    AudioObjectPropertyAddress a=address(field);
    return AudioObjectGetPropertyData(obj,&a,qn,q,&n,value);
}
typedef struct { double sum; double peak; unsigned long count; unsigned long blocks; } Levels;
static OSStatus readAudio(AudioObjectID device, const AudioTimeStamp *now, const AudioBufferList *in,
    const AudioTimeStamp *inputTime, AudioBufferList *out, const AudioTimeStamp *outputTime, void *ctx) {
    if(!in) return 0;
    Levels *l=ctx;
    for(UInt32 ch=0; ch<in->mNumberBuffers; ch++) {
        const AudioBuffer *b=&in->mBuffers[ch]; if(!b->mData) continue;
        const float *p=b->mData;
        for(size_t j=0;j<b->mDataByteSize/sizeof(float);j++){
            double v=p[j]; l->sum+=v*v; l->peak=fmax(l->peak,fabs(v)); l->count++;
        }
    }
    l->blocks++; return 0;
}
int main(int argc, char **argv) { @autoreleasepool {
    if(argc<3 || argc>5) return 2;
    int duration=atoi(argv[1]); if(duration<1||duration>10) return 2;
    NSMutableArray<NSNumber *> *processes=[NSMutableArray array];
    for(int i=2;i<argc;i++){
        pid_t pid=atoi(argv[i]); if(pid<=1) return 2;
        AudioObjectID p=0;
        OSStatus s=get(kAudioObjectSystemObject,kAudioHardwarePropertyTranslatePIDToProcessObject,sizeof(pid),&pid,sizeof(p),&p);
        UInt32 running=0;
        if(!s && p!=kAudioObjectUnknown){get(p,kAudioProcessPropertyIsRunningOutput,0,NULL,sizeof(running),&running);[processes addObject:@(p)];}
        fprintf(stderr,"pid=%d object=%u status=%d runningOutput=%u\n",pid,p,s,running);
    }
    if(!processes.count) return 3;
    CATapDescription *description=[[CATapDescription alloc] initMonoMixdownOfProcesses:processes];
    description.privateTap=YES; description.name=@"FolderSpan isolated simulator levels";
    AudioObjectID tap=0,device=0; AudioDeviceIOProcID proc=NULL;
    OSStatus status=AudioHardwareCreateProcessTap(description,&tap); BOOL started=NO;
    Levels levels={0};
    if(!status) {
        AudioStreamBasicDescription fmt={0};status=get(tap,kAudioTapPropertyFormat,0,NULL,sizeof(fmt),&fmt);
        if(!status && !(fmt.mFormatID==kAudioFormatLinearPCM&&(fmt.mFormatFlags & kAudioFormatFlagIsFloat)&&fmt.mBitsPerChannel==32&&fmt.mChannelsPerFrame==1)) status=-1;
    }
    if(!status) {
        NSDictionary *spec=@{@kAudioAggregateDeviceNameKey:@"FolderSpan dedicated simulator audio meter",@kAudioAggregateDeviceUIDKey:NSUUID.UUID.UUIDString,
            @kAudioAggregateDeviceIsPrivateKey:@YES,@kAudioAggregateDeviceTapAutoStartKey:@YES,
            @kAudioAggregateDeviceTapListKey:@[@{@kAudioSubTapUIDKey:description.UUID.UUIDString}]};
        status=AudioHardwareCreateAggregateDevice((__bridge CFDictionaryRef)spec,&device);
    }
    if(!status) status=AudioDeviceCreateIOProcID(device,readAudio,&levels,&proc);
    if(!status) {status=AudioDeviceStart(device,proc);started=!status;}
    if(started) {sleep(duration);AudioDeviceStop(device,proc);}
    if(proc) AudioDeviceDestroyIOProcID(device,proc);
    if(device) AudioHardwareDestroyAggregateDevice(device);
    if(tap) AudioHardwareDestroyProcessTap(tap);
    printf("{\"status\":%d,\"blocks\":%lu,\"samples\":%lu,\"rms\":%.9f,\"peak\":%.9f}\n",status,levels.blocks,levels.count,levels.count?sqrt(levels.sum/levels.count):0.,levels.peak);
    return status||!levels.count?4:0;
}}
