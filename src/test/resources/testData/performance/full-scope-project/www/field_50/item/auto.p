@field_238[]
$sql[r.id = '$form:id']
^if(def $form:uid){
	$sql[r.field_2132 = '$form:uid']
}
$item[^get_items[
	$.sql[$sql]
	$.limit(1)
	$.offset(0)
	$.field_2375(1)
]]
$item[^item.list.at[first]]

$response:content-type[application/json]
$result[^json:string[$item]]
