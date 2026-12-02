# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий


@CLASS
field_30

@OPTIONS
locals


@auto[]

$self.field_655(true)

$self.field_656[^regex::create[\TestType_591]]
$self.field_657[^regex::create[^^\d+\.\d+^$]]


@string[value;field_28]

$result[^json:string[$value;
	^hash::create[$field_28]
	$.field_658[field_659]
	$.hash[$self.field_660]
]]


@field_660[field_661;value;field_28][locals]

$field_354[^self.field_662[$field_28]]

^if($self.field_655){

	^value.foreach[k;]{

		^if(^k.match[$self.field_656]){

			$hash(true)

			^break[]
		}
	}
}{
	$hash(true)
}
^if($hash){

	$result[^{^#0a^value.foreach[k;v]{${field_354.2}"$k":^if(^self.field_663[$v]){^json:string($v);^json:string[$v;$field_28]}}[,^#0a]^#0a$field_354.1^}]
}{
	$result[^[^#0a^value.foreach[;v]{${field_354.2}^json:string[$v;$field_28]}[,^#0a]^#0a$field_354.1^]]
}

^self.field_664[$field_28;$field_354]

@field_663[value]
$result(false)
^if(def $value && $value is 'string' && (!^value.match[$self.field_656] || ^value.match[$self.field_657]) && $value < 1023){
	$result(true)
}

@field_665[value]
$value[$value]
$result[$value]
^if(def $value && $value is 'string' && !^value.match[$self.field_656]){
	$result($value)
}

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий


@field_662[field_28]

^if(^field_28.contains[field_354] && ($field_28.field_354 is string || $field_28.field_354)){

	^if(!def $field_28.field_354 || !($field_28.field_354 is string)){

		$result[$.2[^#09]]

		$field_28.field_354[$result.2]
	}{
		$result[
			$.1[$field_28.field_354]
		]

		$result.2[$result.1^result.1.left(1)]

		$field_28.field_354[$result.2]
	}
}{
	$result[]
}


@field_664[field_28;field_354]

$result[]

^if(def $field_354.2){
	$field_28.field_354[$field_354.1]
}
