/**
 * SpeechBridge - App Developer Intern Assignment
 * ------------------------------------------------
 * Root UI component. Responsibilities:
 *  - Request RECORD_AUDIO + Bluetooth runtime permissions
 *  - Start/stop the native audio pipeline (capture -> isolate -> BT out)
 *  - Show live status: is the isolation engine currently detecting speech,
 *    and a simple live level meter, driven by events emitted from Kotlin.
 *
 * All actual audio/DSP/Bluetooth work happens natively (see
 * android/app/src/main/java/com/speechbridge/audio/*.kt) because RN's JS
 * thread cannot access raw low-latency audio buffers or Bluetooth SCO
 * routing directly. This screen is purely the control surface.
 */
import React, { useEffect, useRef, useState } from 'react';
import {
  SafeAreaView,
  StatusBar,
  StyleSheet,
  Text,
  TouchableOpacity,
  View,
  PermissionsAndroid,
  Platform,
  Alert,
  Animated,
} from 'react-native';
import { NativeModules, NativeEventEmitter } from 'react-native';

const { SpeechBridge } = NativeModules;
const speechBridgeEmitter = new NativeEventEmitter(SpeechBridge);

export default function App(): JSX.Element {
  const [isRunning, setIsRunning] = useState(false);
  const [isSpeaking, setIsSpeaking] = useState(false);
  const [level, setLevel] = useState(0);
  const levelAnim = useRef(new Animated.Value(0)).current;

  useEffect(() => {
    const sub = speechBridgeEmitter.addListener('SpeechBridgeStatus', (event) => {
      setIsSpeaking(event.isSpeech);
      setLevel(event.level);
      Animated.timing(levelAnim, {
        toValue: Math.min(event.level / 3000, 1),
        duration: 60,
        useNativeDriver: false,
      }).start();
    });
    return () => sub.remove();
  }, [levelAnim]);

  const requestPermissions = async (): Promise<boolean> => {
    if (Platform.OS !== 'android') return true;

    const permissions = [PermissionsAndroid.PERMISSIONS.RECORD_AUDIO];
    if (Platform.Version >= 31) {
      permissions.push(
        PermissionsAndroid.PERMISSIONS.BLUETOOTH_CONNECT,
        PermissionsAndroid.PERMISSIONS.BLUETOOTH_SCAN,
      );
    }
    const results = await PermissionsAndroid.requestMultiple(permissions);
    return Object.values(results).every(
      (r) => r === PermissionsAndroid.RESULTS.GRANTED,
    );
  };

  const handleToggle = async () => {
    if (isRunning) {
      await SpeechBridge.stopPipeline();
      setIsRunning(false);
      setIsSpeaking(false);
      return;
    }

    const granted = await requestPermissions();
    if (!granted) {
      Alert.alert(
        'Permissions required',
        'Microphone and Bluetooth permissions are needed to run SpeechBridge.',
      );
      return;
    }

    try {
      await SpeechBridge.startPipeline();
      setIsRunning(true);
    } catch (e: any) {
      Alert.alert('Failed to start', e?.message ?? 'Unknown error');
    }
  };

  return (
    <SafeAreaView style={styles.container}>
      <StatusBar barStyle="light-content" />
      <View style={styles.header}>
        <Text style={styles.title}>SpeechBridge</Text>
        <Text style={styles.subtitle}>
          Real-time speech isolation → Bluetooth
        </Text>
      </View>

      <View style={styles.meterWrap}>
        <View style={styles.meterTrack}>
          <Animated.View
            style={[
              styles.meterFill,
              {
                width: levelAnim.interpolate({
                  inputRange: [0, 1],
                  outputRange: ['0%', '100%'],
                }),
                backgroundColor: isSpeaking ? '#4ADE80' : '#475569',
              },
            ]}
          />
        </View>
        <Text style={styles.statusText}>
          {!isRunning
            ? 'Stopped'
            : isSpeaking
            ? 'Speech detected — transmitting'
            : 'Listening… (noise suppressed)'}
        </Text>
      </View>

      <TouchableOpacity
        style={[styles.button, isRunning && styles.buttonStop]}
        onPress={handleToggle}
        activeOpacity={0.85}>
        <Text style={styles.buttonText}>
          {isRunning ? 'Stop' : 'Start Listening'}
        </Text>
      </TouchableOpacity>

      <Text style={styles.hint}>
        Pair a Bluetooth headset/speaker before starting for audio to route
        there. See README for setup details.
      </Text>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#0F172A',
    alignItems: 'center',
    justifyContent: 'center',
    padding: 24,
  },
  header: { alignItems: 'center', marginBottom: 40 },
  title: { color: '#F8FAFC', fontSize: 28, fontWeight: '700' },
  subtitle: { color: '#94A3B8', fontSize: 14, marginTop: 6 },
  meterWrap: { width: '100%', marginBottom: 40 },
  meterTrack: {
    height: 14,
    borderRadius: 7,
    backgroundColor: '#1E293B',
    overflow: 'hidden',
  },
  meterFill: { height: '100%', borderRadius: 7 },
  statusText: { color: '#CBD5E1', marginTop: 12, textAlign: 'center' },
  button: {
    backgroundColor: '#4ADE80',
    paddingVertical: 16,
    paddingHorizontal: 48,
    borderRadius: 32,
  },
  buttonStop: { backgroundColor: '#F87171' },
  buttonText: { color: '#0F172A', fontSize: 16, fontWeight: '700' },
  hint: {
    color: '#64748B',
    fontSize: 12,
    marginTop: 24,
    textAlign: 'center',
    paddingHorizontal: 20,
  },
});
